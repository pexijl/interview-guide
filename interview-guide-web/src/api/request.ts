import {emitUnauthorized, getAccessToken} from '../utils/authStorage';
import axios, {type AxiosInstance, type AxiosRequestConfig} from "axios";

declare module 'axios' {
    interface AxiosRequestConfig {
        skipResultTransform?: boolean;
        skipAuthHandling?: boolean;
    }
}

/**
 * 结构化业务/HTTP 错误，保持与 Error / getErrorMessage 完全兼容
 */
export class ApiError extends Error {
    readonly code?: number;
    readonly httpStatus?: number;

    constructor(message: string, code?: number, httpStatus?: number) {
        super(message);
        this.name = 'ApiError';
        this.code = code;
        this.httpStatus = httpStatus;
    }
}

/**
 * 后端统一响应结构
 */
export interface Result<T = unknown> {
    code: number;
    message: string;
    data: T;
}

const SUCCESS_CODE = 200;
const RESULT_BLOB_PARSE_LIMIT = 64 * 1024;

export const API_BASE_URL = import.meta.env.VITE_API_BASE_URL ?? '';

const instance: AxiosInstance = axios.create({
    baseURL: API_BASE_URL,
    timeout: 60000,
});

function isRecord(value: unknown): value is Record<string, unknown> {
    return value !== null && typeof value === 'object';
}

export function isResult(value: unknown): value is Result {
    return isRecord(value)
        && typeof value.code === 'number'
        && typeof value.message === 'string';
}

export function createResultError(
    result: Result,
    httpStatus?: number,
    skipAuthHandling = false
): ApiError {
    if (result.code === 401) {
        if (!skipAuthHandling) {
            emitUnauthorized();
        }
        return new ApiError(result.message || '未登录或令牌已失效', 401, httpStatus);
    }
    if (result.code === 403) {
        return new ApiError(result.message || '无权限执行该操作', 403, httpStatus);
    }
    if (result.code === 8001) {
        return new ApiError(result.message || '请求过于频繁，请稍后再试', 8001, httpStatus);
    }
    return new ApiError(result.message || '请求失败', result.code, httpStatus);
}

export function getResultError(
    value: unknown,
    options?: { skipAuthHandling?: boolean }
): ApiError | null {
    if (!isResult(value) || value.code === SUCCESS_CODE) {
        return null;
    }
    return createResultError(value, undefined, options?.skipAuthHandling ?? false);
}

function parseResultText(text: string): Result | null {
    const trimmed = text.trim();
    if (!trimmed.startsWith('{')) {
        return null;
    }

    try {
        const value = JSON.parse(trimmed) as unknown;
        return isResult(value) ? value : null;
    } catch {
        return null;
    }
}

function shouldTryParseBlob(blob: Blob): boolean {
    const type = blob.type.toLowerCase();
    return type.includes('json')
        || type.startsWith('text/')
        || blob.size <= RESULT_BLOB_PARSE_LIMIT;
}

export async function parseResultPayload(payload: unknown): Promise<Result | null> {
    if (isResult(payload)) {
        return payload;
    }

    if (payload instanceof Blob && shouldTryParseBlob(payload)) {
        return parseResultText(await payload.text());
    }

    if (typeof payload === 'string') {
        return parseResultText(payload);
    }

    return null;
}

export async function resolveBlobDownload(
    blob: Blob,
    options?: { skipAuthHandling?: boolean }
): Promise<Blob> {
    const result = await parseResultPayload(blob);
    if (!result) {
        return blob;
    }

    if (result.code !== SUCCESS_CODE) {
        throw createResultError(result, undefined, options?.skipAuthHandling ?? false);
    }

    throw new Error(result.message && result.message !== 'success'
        ? result.message
        : '文件下载失败：服务端未返回文件内容');
}

async function getErrorFromResponseData(
    data: unknown,
    httpStatus?: number,
    skipAuthHandling = false
): Promise<ApiError | null> {
    const result = await parseResultPayload(data);
    if (!result) {
        return null;
    }

    return createResultError(result, httpStatus, skipAuthHandling);
}

/**
 * 请求拦截器：自动注入 Bearer Token
 */
instance.interceptors.request.use((config) => {
    const token = getAccessToken();
    if (token && !config.headers.get('Authorization')) {
        config.headers.set('Authorization', `Bearer ${token}`);
    }
    return config;
});

/**
 * 响应拦截器
 *
 * 后端约定：所有响应都是 HTTP 200 + Result
 * - code === 200 → 成功，返回 data
 * - code !== 200 → 失败，统一转为 ApiError 并处理 401/403/8001
 */
instance.interceptors.response.use(
    (response) => {
        if (response.config.skipResultTransform) {
            return response;
        }

        const result = response.data as Result;

        // 检查是否是 Result 格式
        if (isResult(result)) {
            if (result.code === SUCCESS_CODE) {
                response.data = result.data;
                return response;
            }
            return Promise.reject(
                createResultError(result, response.status, Boolean(response.config.skipAuthHandling))
            );
        }

        // 非 Result 格式，直接返回
        return response;
    },
    async (error) => {
        const skipAuthHandling = Boolean(error.config?.skipAuthHandling);

        if (error.response) {
            const {data, status} = error.response;
            const responseError = await getErrorFromResponseData(data, status, skipAuthHandling);
            if (responseError) {
                return Promise.reject(responseError);
            }
            if (status === 401) {
                if (!skipAuthHandling) {
                    emitUnauthorized();
                }
                return Promise.reject(new ApiError('未登录或令牌已失效', 401, 401));
            }
            if (status === 403) {
                return Promise.reject(
                    new ApiError('请求被服务端拒绝（403），请检查访问权限或跨域配置', 403, 403)
                );
            }
            return Promise.reject(new ApiError(`请求失败（HTTP ${status}），请稍后重试`, undefined, status));
        }

        const config = error.config;
        const isUpload = config && (
            config.url?.includes('/upload') ||
            config.headers?.['Content-Type']?.toString().includes('multipart')
        );

        if (isUpload) {
            return Promise.reject(new Error('上传失败，可能是网络超时或连接中断，请重试'));
        }

        return Promise.reject(new Error('网络连接失败，请检查网络'));
    }
);

export const request = {
    async get<T>(url: string, config?: AxiosRequestConfig): Promise<T> {
        const res = await instance.get(url, config);
        return res.data;
    },

    async post<T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> {
        const res = await instance.post(url, data, config);
        return res.data;
    },

    async put<T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> {
        const res = await instance.put(url, data, config);
        return res.data;
    },

    async patch<T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> {
        const res = await instance.patch(url, data, config);
        return res.data;
    },

    async delete<T>(url: string, config?: AxiosRequestConfig): Promise<T> {
        const res = await instance.delete(url, config);
        return res.data;
    },

    /**
     * 文件上传
     */
    async upload<T>(url: string, formData: FormData, config?: AxiosRequestConfig): Promise<T> {
        const res = await instance.post(url, formData, {
            timeout: 300000, // 5分钟，与Nginx proxy_read_timeout对齐
            headers: {'Content-Type': 'multipart/form-data'},
            ...config,
        });
        return res.data;
    },

    /**
     * 文件下载，自动识别后端以 Blob 形式返回的 Result.error
     */
    async download(url: string, config?: AxiosRequestConfig): Promise<Blob> {
        const response = await instance.get<Blob>(url, {
            ...config,
            responseType: 'blob',
            skipResultTransform: true,
        });
        return resolveBlobDownload(response.data, {
            skipAuthHandling: config?.skipAuthHandling,
        });
    },

    /**
     * 获取原始实例（用于特殊场景如下载 Blob）
     */
    getInstance(): AxiosInstance {
        return instance;
    },
};

/**
 * 获取错误信息
 */
export function getErrorMessage(error: unknown): string {
    if (error instanceof Error) {
        return error.message;
    }
    return '未知错误';
}

export default request;
