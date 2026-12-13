package com.manbo.infrastructure.ai.speech;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.AiScope;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.Locale;
import java.util.Map;

/**
 * 语音协议适配器包内公共辅助：WebSocket 端点拼接、USER 作用域域名白名单校验与 {@code default_params} 参数安全提取。
 */
final class SpeechParamSupport {

    static final int MAX_PROBE_TIMEOUT_MS = 15_000;
    private static final String ALLOWED_USER_HOST_SUFFIX = ".aliyuncs.com";

    private SpeechParamSupport() {
    }

    /**
     * DashScope SDK 内置 OkHttp 传输不经由 {@code AiClientFactory} 的外部连接池，
     * 对 USER（BYOK）作用域强制限定 wss + 阿里云官方域名白名单，彻底堵死 DNS Rebinding SSRF。
     */
    static void validateDashScopeEndpoint(AiScope scope, String baseUrl) {
        if (scope != AiScope.USER || !StringUtils.hasText(baseUrl)) {
            return;
        }
        URI uri;
        try {
            uri = URI.create(baseUrl.trim());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL, "语音服务 baseUrl 格式非法: " + baseUrl);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"wss".equals(scheme)) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                    "USER 作用域的阿里云实时语音协议仅允许使用 wss:// 加密连接");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.isBlank() || !host.endsWith(ALLOWED_USER_HOST_SUFFIX)) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                    "USER 作用域的阿里云实时语音地址仅允许指向阿里云官方域名（*.aliyuncs.com）");
        }
    }

    static String joinWsUrl(String baseUrl, String endpointPath, String defaultEndpointPath) {
        if (!StringUtils.hasText(baseUrl)) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL, "语音服务 baseUrl 不能为空");
        }
        String normalizedBase = baseUrl.trim();
        while (normalizedBase.endsWith("/")) {
            normalizedBase = normalizedBase.substring(0, normalizedBase.length() - 1);
        }
        String path = StringUtils.hasText(endpointPath) ? endpointPath.trim() : defaultEndpointPath;
        if (!StringUtils.hasText(path)) {
            return normalizedBase;
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        return normalizedBase + path;
    }

    static String requireApiKey(String apiKey, String protocol) {
        if (!StringUtils.hasText(apiKey)) {
            throw new BusinessException(ErrorCode.AI_API_KEY_INVALID,
                    "协议 '" + protocol + "' 必须配置有效的 API Key");
        }
        return apiKey.trim();
    }

    static String getStringParam(Map<String, Object> params, String key, String defaultValue) {
        if (params == null) {
            return defaultValue;
        }
        Object val = params.get(key);
        if (val == null) {
            return defaultValue;
        }
        String s = val.toString().trim();
        return s.isEmpty() ? defaultValue : s;
    }

    static int getIntParam(Map<String, Object> params, String key, int defaultValue) {
        Integer parsed = getOptionalIntParam(params, key);
        return parsed != null ? parsed : defaultValue;
    }

    static Integer getOptionalIntParam(Map<String, Object> params, String key) {
        if (params == null || !params.containsKey(key)) {
            return null;
        }
        Object val = params.get(key);
        if (val instanceof Number n) {
            return n.intValue();
        }
        if (val instanceof String s && StringUtils.hasText(s)) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    static float getFloatParam(Map<String, Object> params, String key, float defaultValue) {
        Float parsed = getOptionalFloatParam(params, key);
        return parsed != null ? parsed : defaultValue;
    }

    static Float getOptionalFloatParam(Map<String, Object> params, String key) {
        if (params == null || !params.containsKey(key)) {
            return null;
        }
        Object val = params.get(key);
        if (val instanceof Number n) {
            return n.floatValue();
        }
        if (val instanceof String s && StringUtils.hasText(s)) {
            try {
                return Float.parseFloat(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    static boolean getBooleanParam(Map<String, Object> params, String key, boolean defaultValue) {
        if (params == null || !params.containsKey(key)) {
            return defaultValue;
        }
        Object val = params.get(key);
        if (val instanceof Boolean b) {
            return b;
        }
        if (val instanceof String s && StringUtils.hasText(s)) {
            return Boolean.parseBoolean(s.trim());
        }
        return defaultValue;
    }
}
