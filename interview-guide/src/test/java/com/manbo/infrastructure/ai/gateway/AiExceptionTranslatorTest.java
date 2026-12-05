package com.manbo.infrastructure.ai.gateway;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.openai.core.JsonField;
import com.openai.core.http.Headers;
import com.openai.errors.*;
import com.openai.models.ErrorObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("AI 上游异常归一化器")
class AiExceptionTranslatorTest {

    private final AiExceptionTranslator translator = new AiExceptionTranslator();

    // ==================== BusinessException 透传 ====================

    private static Headers headers() {
        return Headers.builder().build();
    }

    private static JsonField<ErrorObject> error() {
        return JsonField.of(new ErrorObject.Builder()
                .code("invalid_api_key")
                .message("upstream error")
                .param("model")
                .type("invalid_request_error")
                .build());
    }

    // ==================== OpenAI SDK 异常 ====================

    private static RestClientResponseException restClientResponse(int status) {
        return new RestClientResponseException("rest error", status, "status text",
                new HttpHeaders(), new byte[0], StandardCharsets.UTF_8);
    }

    private static WebClientResponseException webClientResponse(int status) {
        return WebClientResponseException.create(status, "status text",
                new HttpHeaders(), new byte[0], StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("TC-01 已是 BusinessException 时原样返回")
    void tc01_businessExceptionPassthrough() {
        BusinessException upstream = new BusinessException(ErrorCode.AI_MODEL_NOT_FOUND, "模型不存在");

        assertThat(translator.translate(upstream)).isSameAs(upstream);
    }

    @Test
    @DisplayName("TC-02 只有顶层 BusinessException 才透传，嵌套在 cause 链中会被重新归一化")
    void tc02_businessExceptionInCauseChain() {
        BusinessException upstream = new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED, "评估失败");
        RuntimeException wrapper = new RuntimeException("wrapper", upstream);

        BusinessException result = translator.translate(wrapper);

        assertThat(result).isNotSameAs(upstream);
        assertThat(result.getCode()).isEqualTo(ErrorCode.AI_SERVICE_ERROR.getCode());
    }

    @Test
    @DisplayName("TC-03 UnauthorizedException → 7004 鉴权失败")
    void tc03_unauthorized() {
        BusinessException result = translator.translate(UnauthorizedException.builder()
                .headers(headers())
                .error(error())
                .build());

        assertThat(result.getCode()).isEqualTo(ErrorCode.AI_API_KEY_INVALID.getCode());
        assertThat(result.getMessage()).contains("鉴权失败");
    }

    @Test
    @DisplayName("TC-04 PermissionDeniedException → 7004 鉴权失败")
    void tc04_permissionDenied() {
        BusinessException result = translator.translate(PermissionDeniedException.builder()
                .headers(headers())
                .error(error())
                .build());

        assertThat(result.getCode()).isEqualTo(ErrorCode.AI_API_KEY_INVALID.getCode());
    }

    @Test
    @DisplayName("TC-05 RateLimitException → 7005 频率超限")
    void tc05_rateLimit() {
        BusinessException result = translator.translate(RateLimitException.builder()
                .headers(headers())
                .error(error())
                .build());

        assertThat(result.getCode()).isEqualTo(ErrorCode.AI_RATE_LIMIT_EXCEEDED.getCode());
        assertThat(result.getMessage()).contains("频率超限");
    }

    @Test
    @DisplayName("TC-06 InternalServerException → 7001 上游不可用")
    void tc06_internalServer() {
        BusinessException result = translator.translate(InternalServerException.builder()
                .statusCode(500)
                .headers(headers())
                .error(error())
                .build());

        assertThat(result.getCode()).isEqualTo(ErrorCode.AI_SERVICE_UNAVAILABLE.getCode());
        assertThat(result.getMessage()).contains("暂时不可用");
    }

    @Test
    @DisplayName("TC-07 OpenAIIoException（无超时）→ 7001 网络连接失败")
    void tc07_openAiIoException() {
        BusinessException result = translator.translate(new OpenAIIoException("connection reset"));

        assertThat(result.getCode()).isEqualTo(ErrorCode.AI_SERVICE_UNAVAILABLE.getCode());
        assertThat(result.getMessage()).contains("网络连接失败");
    }

    // ==================== Spring RestClient 异常 ====================

    @Test
    @DisplayName("TC-08 OpenAIIoException + 超时 cause → 7002 响应超时")
    void tc08_openAiIoExceptionWithTimeout() {
        BusinessException result = translator.translate(
                new OpenAIIoException("read timed out", new SocketTimeoutException("read timed out")));

        assertThat(result.getCode()).isEqualTo(ErrorCode.AI_SERVICE_TIMEOUT.getCode());
        assertThat(result.getMessage()).contains("超时");
    }

    @Test
    @DisplayName("TC-09 其他 OpenAIServiceException（BadRequest）→ 7003 调用失败")
    void tc09_otherServiceException() {
        BusinessException result = translator.translate(BadRequestException.builder()
                .headers(headers())
                .error(error())
                .build());

        assertThat(result.getCode()).isEqualTo(ErrorCode.AI_SERVICE_ERROR.getCode());
        assertThat(result.getMessage()).contains("调用失败");
    }

    @Test
    @DisplayName("TC-10 OpenAI 异常被上层异常包裹时仍可识别")
    void tc10_openAiExceptionWrapped() {
        RuntimeException wrapper = new RuntimeException("outer",
                new IllegalStateException("middle", RateLimitException.builder()
                        .headers(headers())
                        .error(error())
                        .build()));

        assertThat(translator.translate(wrapper).getCode())
                .isEqualTo(ErrorCode.AI_RATE_LIMIT_EXCEEDED.getCode());
    }

    @Test
    @DisplayName("TC-11 cause 链超过 16 层时不再向下识别，落回 7003")
    void tc11_causeChainTooDeep() {
        Throwable root = UnauthorizedException.builder().headers(headers()).error(error()).build();
        for (int i = 0; i < 20; i++) {
            root = new RuntimeException("layer-" + i, root);
        }

        assertThat(translator.translate(root).getCode()).isEqualTo(ErrorCode.AI_SERVICE_ERROR.getCode());
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    @DisplayName("TC-12 RestClient 401/403 → 7004 鉴权失败")
    void tc12_restClientAuthFailure(int status) {
        BusinessException result = translator.translate(restClientResponse(status));

        assertThat(result.getCode()).isEqualTo(ErrorCode.AI_API_KEY_INVALID.getCode());
    }

    @Test
    @DisplayName("TC-13 RestClient 429 → 7005 频率超限")
    void tc13_restClientRateLimit() {
        assertThat(translator.translate(restClientResponse(429)).getCode())
                .isEqualTo(ErrorCode.AI_RATE_LIMIT_EXCEEDED.getCode());
    }

    // ==================== Spring WebClient 异常 ====================

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503})
    @DisplayName("TC-14 RestClient 5xx → 7001 上游不可用")
    void tc14_restClientServerError(int status) {
        assertThat(translator.translate(restClientResponse(status)).getCode())
                .isEqualTo(ErrorCode.AI_SERVICE_UNAVAILABLE.getCode());
    }

    @Test
    @DisplayName("TC-15 RestClient 其他状态码 → 7003，消息带 HTTP 状态码")
    void tc15_restClientOtherStatus() {
        BusinessException result = translator.translate(restClientResponse(400));

        assertThat(result.getCode()).isEqualTo(ErrorCode.AI_SERVICE_ERROR.getCode());
        assertThat(result.getMessage()).contains("HTTP 400");
    }

    @Test
    @DisplayName("TC-16 HttpClientErrorException / HttpServerErrorException 同样按状态码映射")
    void tc16_concreteRestClientExceptions() {
        assertThat(translator.translate(new HttpClientErrorException(HttpStatus.UNAUTHORIZED)).getCode())
                .isEqualTo(ErrorCode.AI_API_KEY_INVALID.getCode());
        assertThat(translator.translate(new HttpClientErrorException(HttpStatus.TOO_MANY_REQUESTS)).getCode())
                .isEqualTo(ErrorCode.AI_RATE_LIMIT_EXCEEDED.getCode());
        assertThat(translator.translate(new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE)).getCode())
                .isEqualTo(ErrorCode.AI_SERVICE_UNAVAILABLE.getCode());
    }

    @Test
    @DisplayName("TC-17 RestClient 异常被包裹时仍可识别")
    void tc17_restClientExceptionWrapped() {
        RuntimeException wrapper = new RuntimeException("outer", restClientResponse(429));

        assertThat(translator.translate(wrapper).getCode())
                .isEqualTo(ErrorCode.AI_RATE_LIMIT_EXCEEDED.getCode());
    }

    // ==================== 超时与断网 ====================

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    @DisplayName("TC-18 WebClient 401/403 → 7004 鉴权失败")
    void tc18_webClientAuthFailure(int status) {
        assertThat(translator.translate(webClientResponse(status)).getCode())
                .isEqualTo(ErrorCode.AI_API_KEY_INVALID.getCode());
    }

    @Test
    @DisplayName("TC-19 WebClient 429 → 7005 频率超限")
    void tc19_webClientRateLimit() {
        assertThat(translator.translate(webClientResponse(429)).getCode())
                .isEqualTo(ErrorCode.AI_RATE_LIMIT_EXCEEDED.getCode());
    }

    @Test
    @DisplayName("TC-20 WebClient 5xx → 7001 上游不可用")
    void tc20_webClientServerError() {
        assertThat(translator.translate(webClientResponse(503)).getCode())
                .isEqualTo(ErrorCode.AI_SERVICE_UNAVAILABLE.getCode());
    }

    // ==================== 兜底与 cause 保留 ====================

    @Test
    @DisplayName("TC-21 WebClient 其他状态码 → 7003，消息带 HTTP 状态码")
    void tc21_webClientOtherStatus() {
        BusinessException result = translator.translate(webClientResponse(404));

        assertThat(result.getCode()).isEqualTo(ErrorCode.AI_SERVICE_ERROR.getCode());
        assertThat(result.getMessage()).contains("HTTP 404");
    }

    @Test
    @DisplayName("TC-22 SocketTimeoutException / HttpTimeoutException / TimeoutException → 7002 响应超时")
    void tc22_timeoutExceptions() {
        assertThat(translator.translate(new SocketTimeoutException("read timed out")).getCode())
                .isEqualTo(ErrorCode.AI_SERVICE_TIMEOUT.getCode());
        assertThat(translator.translate(new HttpTimeoutException("request timed out")).getCode())
                .isEqualTo(ErrorCode.AI_SERVICE_TIMEOUT.getCode());
        assertThat(translator.translate(new TimeoutException("timeout")).getCode())
                .isEqualTo(ErrorCode.AI_SERVICE_TIMEOUT.getCode());
    }

    @Test
    @DisplayName("TC-23 超时被包裹在深层 cause 中仍识别为 7002")
    void tc23_timeoutWrapped() {
        RuntimeException wrapper = new RuntimeException("outer",
                new IllegalStateException("middle", new SocketTimeoutException("read timed out")));

        assertThat(translator.translate(wrapper).getCode()).isEqualTo(ErrorCode.AI_SERVICE_TIMEOUT.getCode());
    }

    // ==================== 辅助方法 ====================

    @Test
    @DisplayName("TC-24 ResourceAccessException / WebClientRequestException → 7001 网络连接失败")
    void tc24_networkFailures() {
        BusinessException rest = translator.translate(
                new ResourceAccessException("io error", new IOException("connection refused")));
        BusinessException web = translator.translate(new WebClientRequestException(
                new IOException("connection refused"), HttpMethod.POST, URI.create("http://localhost/api"),
                new HttpHeaders()));

        assertThat(rest.getCode()).isEqualTo(ErrorCode.AI_SERVICE_UNAVAILABLE.getCode());
        assertThat(rest.getMessage()).contains("网络连接失败");
        assertThat(web.getCode()).isEqualTo(ErrorCode.AI_SERVICE_UNAVAILABLE.getCode());
    }

    @Test
    @DisplayName("TC-25 未识别的异常 → 7003 调用失败")
    void tc25_unknownException() {
        BusinessException result = translator.translate(new IllegalStateException("unexpected"));

        assertThat(result.getCode()).isEqualTo(ErrorCode.AI_SERVICE_ERROR.getCode());
        assertThat(result.getMessage()).contains("调用失败");
    }

    @Test
    @DisplayName("TC-26 归一化后的异常保留原始 cause")
    void tc26_causePreserved() {
        IllegalStateException original = new IllegalStateException("unexpected");

        assertThat(translator.translate(original).getCause()).isSameAs(original);
    }

    @Test
    @DisplayName("TC-27 输入为 null 时不抛异常，落回 7003")
    void tc27_nullInput() {
        assertThat(translator.translate(null).getCode()).isEqualTo(ErrorCode.AI_SERVICE_ERROR.getCode());
    }
}
