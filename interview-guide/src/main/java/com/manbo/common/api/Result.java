package com.manbo.common.api;

import com.manbo.common.constant.CommonConstants;
import com.manbo.common.exception.ErrorCode;
import lombok.Getter;

/**
 * 统一响应结果（code / message / data 三段式）。
 *
 * <p>实例不可变，且构造器私有——外部只能通过 {@link #success} / {@link #error} 静态工厂创建，
 * 从而保证 code 与 message 的自洽：成功恒为 200，失败由 {@link ErrorCode} 统一提供码值，
 * 协议约定的字面量不会散落到各调用处。</p>
 *
 * @param <T> 业务数据类型，无返回内容时为 null
 */
@Getter
public final class Result<T> {

    /**
     * 成功响应的固定提示语，仅在此处定义一次
     */
    private static final String SUCCESS_MESSAGE = "success";

    /**
     * 业务状态码，200 表示成功，其余见 {@link ErrorCode}
     */
    private final Integer code;

    /**
     * 提示信息，成功时为 success，失败时为可直接展示给用户的文案
     */
    private final String message;

    /**
     * 业务数据，失败或无返回内容时为 null
     */
    private final T data;

    /**
     * 私有构造器：全类唯一的实例化入口，外部无法 new。
     *
     * @param code    业务状态码，调用方保证非 null
     * @param message 提示信息
     * @param data    业务数据，可为 null
     */
    private Result(Integer code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
    }

    // ==================== 成功 ====================

    /**
     * 成功，不携带业务数据。
     * <p>适用于删除、更新等只告知"操作成功"、无需回传实体的接口。
     */
    public static <T> Result<T> success() {
        return new Result<>(CommonConstants.StatusCode.SUCCESS, SUCCESS_MESSAGE, null);
    }

    /**
     * 成功，携带业务数据（最常用）。
     *
     * @param data 需要返回给前端的业务数据，可为 null
     */
    public static <T> Result<T> success(T data) {
        return new Result<>(CommonConstants.StatusCode.SUCCESS, SUCCESS_MESSAGE, data);
    }

    /**
     * 成功，自定义提示语 + 业务数据。
     * <p>用于需要给前端一句明确文案的场景，如"面试已提交，正在生成评估报告"。
     */
    public static <T> Result<T> success(String message, T data) {
        return new Result<>(CommonConstants.StatusCode.SUCCESS, message, data);
    }

    // ==================== 失败 ====================

    /**
     * 失败，使用默认 500 码 + 自定义提示语。
     * <p>兜底用法；已有明确错误语义时请优先使用 {@link #error(ErrorCode)}。
     */
    public static <T> Result<T> error(String message) {
        return new Result<>(CommonConstants.StatusCode.SERVER_ERROR, message, null);
    }

    /**
     * 失败，完全自定义状态码与提示语。
     * <p>仅在需要返回 {@link ErrorCode} 体系外的码值（如对接第三方规范）时使用。
     */
    public static <T> Result<T> error(Integer code, String message) {
        return new Result<>(code, message, null);
    }

    /**
     * 失败，码值与提示语均取自错误码枚举（推荐的失败构造方式）。
     *
     * @param errorCode 错误码枚举，如 {@code ErrorCode.RESUME_NOT_FOUND}
     */
    public static <T> Result<T> error(ErrorCode errorCode) {
        return new Result<>(errorCode.getCode(), errorCode.getMessage(), null);
    }

    /**
     * 失败，沿用枚举的码值，但覆盖其默认提示语。
     * <p>用于同一错误码下需要补充上下文，如 {@code error(ErrorCode.RESUME_NOT_FOUND, "简历 1024 不存在")}。
     */
    public static <T> Result<T> error(ErrorCode errorCode, String message) {
        return new Result<>(errorCode.getCode(), message, null);
    }

    // ==================== 判定 ====================

    /**
     * 判断本次响应是否成功。
     * <p>{@code StatusCode.SUCCESS} 是 int 常量，与 Integer 比较时自动拆箱按数值比较，
     * 不涉及引用比较；code 由静态工厂赋值，恒不为 null。
     */
    public boolean isSuccess() {
        return CommonConstants.StatusCode.SUCCESS == this.code;
    }
}
