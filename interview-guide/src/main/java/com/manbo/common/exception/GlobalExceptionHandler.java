package com.manbo.common.exception;

import com.manbo.common.api.Result;
import com.manbo.common.log.ErrorLogSanitizer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.net.SocketTimeoutException;
import java.util.stream.Collectors;

/**
 * 全局异常处理器
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 处理业务异常
     */
    @ExceptionHandler(BusinessException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleBusinessException(BusinessException e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            message = ErrorCode.INTERNAL_ERROR.getMessage();
        }
        // message 已随响应体返回前端，入日志不额外扩大暴露面；
        // cause 只记类型，避免底层 SDK 异常把 Prompt、文件路径等带出来
        log.warn("业务异常: code={}, message={}, cause={}", e.getCode(), message,
                e.getCause() == null ? "none" : ErrorLogSanitizer.summarize(e.getCause()));
        return Result.error(e.getCode(), message);
    }

    /**
     * 处理参数校验异常
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleValidationException(MethodArgumentNotValidException e) {
        return handleBindingFailure(e.getBindingResult(), "参数校验失败");
    }

    /**
     * 处理绑定异常
     */
    @ExceptionHandler(BindException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleBindException(BindException e) {
        return handleBindingFailure(e.getBindingResult(), "参数绑定失败");
    }

    /**
     * 校验失败文案的统一提取。
     * <p>类级约束只出现在 globalErrors，fieldErrors 可能为空；两者的 defaultMessage 都可能为 null。
     */
    private Result<Void> handleBindingFailure(BindingResult bindingResult, String scene) {
        String message = bindingResult.getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .filter(m -> m != null && !m.isBlank())
                .collect(Collectors.joining(", "));
        if (message.isBlank()) {
            message = bindingResult.getGlobalErrors().stream()
                    .map(ObjectError::getDefaultMessage)
                    .filter(m -> m != null && !m.isBlank())
                    .collect(Collectors.joining(", "));
        }
        if (message.isBlank()) {
            message = ErrorCode.BAD_REQUEST.getMessage();
        }
        log.warn("{}: {}", scene, message);
        return Result.error(ErrorCode.BAD_REQUEST, message);
    }

    /**
     * 处理请求体无法反序列化（JSON 语法错误、字段类型不匹配等）
     * <p>原始 message 会回显报文片段，不得进日志或响应
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleHttpMessageNotReadableException(HttpMessageNotReadableException e) {
        log.warn("请求体解析失败: {}", ErrorLogSanitizer.summarize(e));
        return Result.error(ErrorCode.BAD_REQUEST, "请求体格式错误");
    }

    /**
     * 处理路径变量 / 查询参数类型不匹配（如 /resume/abc 期望 Long）
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleMethodArgumentTypeMismatchException(MethodArgumentTypeMismatchException e) {
        log.warn("参数类型不匹配: name={}, requiredType={}", e.getName(),
                e.getRequiredType() == null ? "unknown" : e.getRequiredType().getSimpleName());
        return Result.error(ErrorCode.BAD_REQUEST, "参数 " + e.getName() + " 类型错误");
    }

    /**
     * 处理缺少必填请求参数
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleMissingServletRequestParameterException(MissingServletRequestParameterException e) {
        log.warn("缺少必填参数: name={}", e.getParameterName());
        return Result.error(ErrorCode.BAD_REQUEST, "缺少必填参数: " + e.getParameterName());
    }

    /**
     * 处理文件上传大小超限异常
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException e) {
        log.warn("文件上传大小超限: {}", ErrorLogSanitizer.summarize(e));
        return Result.error(ErrorCode.BAD_REQUEST, "文件大小超过限制");
    }

    /**
     * 处理非法参数异常
     * <p>message 多为内部实现细节（或 JDK 解析异常回显的用户输入），不下发也不入日志
     */
    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleIllegalArgumentException(IllegalArgumentException e) {
        log.warn("非法参数: {}", ErrorLogSanitizer.summarize(e));
        return Result.error(ErrorCode.BAD_REQUEST);
    }

    /**
     * 处理 AI 服务网络异常（SSL握手失败、连接超时等）
     * 统一返回 HTTP 200，通过业务错误码区分异常类型
     */
    @ExceptionHandler(ResourceAccessException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleResourceAccessException(ResourceAccessException e) {
        log.error("AI服务连接失败: {}", ErrorLogSanitizer.summarize(e),
                ErrorLogSanitizer.forLogging(e));

        return switch (e.getCause()) {
            case SocketTimeoutException _ -> Result.error(ErrorCode.AI_SERVICE_TIMEOUT, "AI服务响应超时，请稍后重试");
            case null, default -> {
                String message = e.getMessage();
                if (message != null && message.contains("handshake")) {
                    yield Result.error(ErrorCode.AI_SERVICE_UNAVAILABLE, "AI服务连接失败（网络不稳定），请检查网络或稍后重试");
                }
                yield Result.error(ErrorCode.AI_SERVICE_UNAVAILABLE);
            }
        };
    }

    /**
     * 处理 AI 服务返回非 2xx 响应
     * <p>RestClientResponseException 是 RestClientException 的子类，会优先于下方 handler 被选中
     */
    @ExceptionHandler(RestClientResponseException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleRestClientResponseException(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        log.error("AI服务返回错误状态: status={}", status);
        return switch (status) {
            case 401, 403 -> Result.error(ErrorCode.AI_API_KEY_INVALID, "AI服务密钥无效，请联系管理员");
            case 429 -> Result.error(ErrorCode.AI_RATE_LIMIT_EXCEEDED, "AI服务调用过于频繁，请稍后重试");
            default -> Result.error(ErrorCode.AI_SERVICE_ERROR, "AI服务调用失败，请稍后重试");
        };
    }

    /**
     * 处理 AI 服务调用异常（不含带状态码的响应异常）
     * 统一返回 HTTP 200，通过业务错误码区分异常类型
     */
    @ExceptionHandler(RestClientException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleRestClientException(RestClientException e) {
        log.error("AI服务调用失败: {}", ErrorLogSanitizer.summarize(e),
                ErrorLogSanitizer.forLogging(e));
        return Result.error(ErrorCode.AI_SERVICE_ERROR, "AI服务调用失败，请稍后重试");
    }

    /**
     * 处理 404 - 资源未找到异常
     */
    @ExceptionHandler(NoResourceFoundException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleNoResourceFoundException(NoResourceFoundException e) {
        log.warn("资源未找到: {}", e.getResourcePath());
        return Result.error(ErrorCode.NOT_FOUND, "API 接口不存在");
    }

    /**
     * 处理请求方法不支持异常
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleHttpRequestMethodNotSupportedException(HttpRequestMethodNotSupportedException e) {
        log.warn("请求方法不支持: {} {}", e.getMethod(), e.getSupportedHttpMethods());
        return Result.error(ErrorCode.METHOD_NOT_ALLOWED, "请求方法不支持: " + e.getMethod());
    }

    /**
     * 处理其他未知异常
     * 统一返回 HTTP 200，通过业务错误码区分异常类型
     */
    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleException(Exception e) {
        log.error("系统异常: {}", ErrorLogSanitizer.summarize(e),
                ErrorLogSanitizer.forLogging(e));
        return Result.error(ErrorCode.INTERNAL_ERROR, "系统繁忙，请稍后重试");
    }
}
