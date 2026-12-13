package com.manbo.infrastructure.ai.runtime;

/**
 * ChatClient 装配配方，对应 {@link com.manbo.infrastructure.ai.AdvisorPolicy} 的三类调用场景。
 */
public enum ChatProfile {

    /**
     * 默认对话：SkillsTool + ToolCallingAdvisor（不写历史）+ SimpleLoggerAdvisor + SafeGuardAdvisor。
     */
    DEFAULT,

    /**
     * 纯问答/结构化出题：不挂载任何工具，仅保留 SafeGuardAdvisor。
     */
    PLAIN,

    /**
     * 语音面试：SkillsTool + ToolCallingAdvisor（写历史）+ SafeGuardAdvisor。
     */
    VOICE
}
