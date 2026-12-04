package com.manbo.modules.aiprovider.model;

/**
 * AI 配置作用域。
 */
public enum AiScope {

    /**
     * 系统级作用域。
     *
     * <p>配置由系统/管理员统一维护，对所有用户生效，作为全局默认值。
     * 用户级配置未设置时回退到此作用域。</p>
     */
    SYSTEM,

    /**
     * 用户级作用域。
     *
     * <p>配置由单个用户自行维护，仅对该用户生效。
     * 存在时通常优先于 {@link #SYSTEM} 级配置。</p>
     */
    USER
}
