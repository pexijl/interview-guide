package com.manbo.common.exception;

import lombok.Getter;

/**
 * 业务异常：可预期的业务规则冲突，携带业务错误码。
 *
 * <p>继承 {@link RuntimeException} 而非受检异常——业务失败属于正常控制流，
 * 不应强制调用链每一层声明 {@code throws}。
 *
 * <p>{@link #getCode()} 与 {@code Result.code} 同源，由 {@code GlobalExceptionHandler}
 * 统一转为「HTTP 200 + body.code」响应；提示语直接复用 {@link Throwable#getMessage()}，
 * 不再单独声明同名字段，避免与 {@code detailMessage} 双写。
 */
@Getter
public class BusinessException extends RuntimeException {

    /**
     * 业务错误码，取自 {@link ErrorCode}，不为 null
     */
    private final Integer code;

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.getMessage(), null);
    }

    public BusinessException(ErrorCode errorCode, String message) {
        this(errorCode, message, null);
    }

    public BusinessException(Integer code, String message) {
        super(message);
        this.code = code;
    }

    public BusinessException(String message) {
        this(ErrorCode.INTERNAL_ERROR.getCode(), message);
    }

    public BusinessException(String message, Throwable cause) {
        super(message, cause);
        this.code = ErrorCode.INTERNAL_ERROR.getCode();
    }

    public BusinessException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.code = errorCode.getCode();
    }
}
