package com.manbo.infrastructure.ai.gateway;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.TimeoutException;

/**
 * 多协议 AI 上游异常归一化器：将 OpenAI SDK / Spring HTTP / Ollama 等各异异常
 * 统一翻译为标准 {@link BusinessException}（{@code ErrorCode} 7xxx）。
 */
@Component
public class AiExceptionTranslator {

    public BusinessException translate(Throwable throwable) {
        if (throwable instanceof BusinessException be) {
            return be;
        }

        // 1. OpenAI Java SDK 异常体系
        if (hasCause(throwable, com.openai.errors.UnauthorizedException.class)
                || hasCause(throwable, com.openai.errors.PermissionDeniedException.class)) {
            return new BusinessException(ErrorCode.AI_API_KEY_INVALID, "AI 服务鉴权失败，请检查 API Key 配置", throwable);
        }
        if (hasCause(throwable, com.openai.errors.RateLimitException.class)) {
            return new BusinessException(ErrorCode.AI_RATE_LIMIT_EXCEEDED, "AI 服务调用频率超限，请稍后重试", throwable);
        }
        if (hasCause(throwable, com.openai.errors.InternalServerException.class)) {
            return new BusinessException(ErrorCode.AI_SERVICE_UNAVAILABLE, "AI 上游服务暂时不可用，请稍后重试", throwable);
        }
        if (hasCause(throwable, com.openai.errors.OpenAIIoException.class)) {
            return isTimeout(throwable)
                    ? new BusinessException(ErrorCode.AI_SERVICE_TIMEOUT, "AI 服务响应超时，请稍后重试", throwable)
                    : new BusinessException(ErrorCode.AI_SERVICE_UNAVAILABLE, "AI 服务网络连接失败，请稍后重试", throwable);
        }
        if (hasCause(throwable, com.openai.errors.OpenAIServiceException.class)) {
            return new BusinessException(ErrorCode.AI_SERVICE_ERROR, "AI 服务调用失败，请稍后重试", throwable);
        }

        // 1.5 Anthropic Java SDK 异常体系（使用全限定名避免与 com.openai.errors.* 同名冲突）
        if (hasCause(throwable, com.anthropic.errors.UnauthorizedException.class)
                || hasCause(throwable, com.anthropic.errors.PermissionDeniedException.class)) {
            return new BusinessException(ErrorCode.AI_API_KEY_INVALID, "AI 服务鉴权失败，请检查 API Key 配置", throwable);
        }
        if (hasCause(throwable, com.anthropic.errors.RateLimitException.class)) {
            return new BusinessException(ErrorCode.AI_RATE_LIMIT_EXCEEDED, "AI 服务调用频率超限，请稍后重试", throwable);
        }
        if (hasCause(throwable, com.anthropic.errors.InternalServerException.class)) {
            return new BusinessException(ErrorCode.AI_SERVICE_UNAVAILABLE, "AI 上游服务暂时不可用，请稍后重试", throwable);
        }
        if (hasCause(throwable, com.anthropic.errors.AnthropicIoException.class)) {
            return isTimeout(throwable)
                    ? new BusinessException(ErrorCode.AI_SERVICE_TIMEOUT, "AI 服务响应超时，请稍后重试", throwable)
                    : new BusinessException(ErrorCode.AI_SERVICE_UNAVAILABLE, "AI 服务网络连接失败，请稍后重试", throwable);
        }
        com.anthropic.errors.AnthropicServiceException anthropicEx =
                findCause(throwable, com.anthropic.errors.AnthropicServiceException.class);
        if (anthropicEx != null) {
            return mapHttpStatus(anthropicEx.statusCode(), throwable);
        }

        // 2. Spring RestClient / WebClient 异常（Ollama 及 HTTP 协议适配器）
        RestClientResponseException restEx = findCause(throwable, RestClientResponseException.class);
        if (restEx != null) {
            return mapHttpStatus(restEx.getStatusCode().value(), throwable);
        }
        WebClientResponseException webEx = findCause(throwable, WebClientResponseException.class);
        if (webEx != null) {
            return mapHttpStatus(webEx.getStatusCode().value(), throwable);
        }

        // 3. 网络与超时异常
        if (isTimeout(throwable)) {
            return new BusinessException(ErrorCode.AI_SERVICE_TIMEOUT, "AI 服务响应超时，请稍后重试", throwable);
        }
        if (hasCause(throwable, ResourceAccessException.class)
                || hasCause(throwable, WebClientRequestException.class)) {
            return new BusinessException(ErrorCode.AI_SERVICE_UNAVAILABLE, "AI 服务网络连接失败，请检查服务地址与网络", throwable);
        }

        return new BusinessException(ErrorCode.AI_SERVICE_ERROR, "AI 服务调用失败，请稍后重试", throwable);
    }

    private BusinessException mapHttpStatus(int statusCode, Throwable cause) {
        if (statusCode == 401 || statusCode == 403) {
            return new BusinessException(ErrorCode.AI_API_KEY_INVALID, "AI 服务鉴权失败，请检查 API Key 配置", cause);
        }
        if (statusCode == 429) {
            return new BusinessException(ErrorCode.AI_RATE_LIMIT_EXCEEDED, "AI 服务调用频率超限，请稍后重试", cause);
        }
        if (statusCode >= 500) {
            return new BusinessException(ErrorCode.AI_SERVICE_UNAVAILABLE, "AI 上游服务暂时不可用，请稍后重试", cause);
        }
        return new BusinessException(ErrorCode.AI_SERVICE_ERROR, "AI 服务请求失败 (HTTP " + statusCode + ")", cause);
    }

    private boolean isTimeout(Throwable t) {
        return hasCause(t, SocketTimeoutException.class)
                || hasCause(t, HttpTimeoutException.class)
                || hasCause(t, TimeoutException.class);
    }

    private <T extends Throwable> boolean hasCause(Throwable root, Class<T> type) {
        return findCause(root, type) != null;
    }

    private <T extends Throwable> T findCause(Throwable root, Class<T> type) {
        Throwable cur = root;
        int depth = 0;
        while (cur != null && depth++ < 16) {
            if (type.isInstance(cur)) {
                return type.cast(cur);
            }
            cur = cur.getCause();
        }
        return null;
    }
}
