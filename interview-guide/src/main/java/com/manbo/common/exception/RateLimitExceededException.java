package com.manbo.common.exception;

/**
 * 限流异常。
 *
 * <p>超过 {@code @RateLimit} 阈值且未配置降级方法时，由限流切面抛出，
 * 经 {@link GlobalExceptionHandler} 转为「HTTP 200 + code 8001」的响应。
 * 本项目的协议是「HTTP 恒 200，业务语义全在 body.code」，因此这里刻意
 * 不使用 HTTP 429——网关与前端统一只看 body.code。</p>
 *
 * <p>单独成类而不直接抛 {@link BusinessException}，是为了让切面与调用方
 * 能按<b>类型</b>识别限流场景（后续接入 Retry-After 提示、统一降级、
 * 单独埋点都从这里切入），而不必散落 {@code code == 8001} 这样的魔法值。</p>
 */
public class RateLimitExceededException extends BusinessException {

    /**
     * 使用 {@link ErrorCode#RATE_LIMIT_EXCEEDED} 的默认提示语（推荐的抛法）。
     */
    public RateLimitExceededException() {
        super(ErrorCode.RATE_LIMIT_EXCEEDED);
    }

    /**
     * 覆盖默认提示语，用于补充限流窗口等上下文。
     */
    public RateLimitExceededException(String message) {
        super(ErrorCode.RATE_LIMIT_EXCEEDED, message);
    }

    /**
     * 携带根因，便于排查触发限流的底层异常（如 Redis 不可用）。
     */
    public RateLimitExceededException(String message, Throwable cause) {
        super(ErrorCode.RATE_LIMIT_EXCEEDED, message, cause);
    }
}
