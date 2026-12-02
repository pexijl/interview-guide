package com.manbo.common.constant;

/**
 * 通用业务默认值。
 *
 * <p>状态码不在此维护：成功码固定在 {@code Result} 内，失败码统一由
 * {@link com.manbo.common.exception.ErrorCode} 提供，避免同一码值出现两个名字。
 */
public final class CommonConstants {

    private CommonConstants() {
    }

    /**
     * 面试相关默认值
     */
    public static final class InterviewDefaults {

        /**
         * 默认技能模板
         */
        public static final String SKILL_ID = "java-backend";

        /**
         * 默认难度
         */
        public static final String DIFFICULTY = "mid";

        private InterviewDefaults() {
        }
    }
}
