package com.manbo.common.model;

/**
 * 通用会话状态枚举，供面试会话与知识库问答会话共用。
 * <p>
 * 单个状态本身不描述流转规则，允许的状态迁移由 {@link SessionStateMachine}
 * 按 {@link SessionStateMachine.Flow}（文字面试 / 语音面试 / 知识库问答）分别约束。
 * <p>
 * 状态语义：
 * <ul>
 *   <li>{@link #CREATED}：会话已创建、题目已落库，但尚未开始作答。</li>
 *   <li>{@link #IN_PROGRESS}：面试或问答进行中。</li>
 *   <li>{@link #PAUSED}：会话已暂停，可恢复为进行中。</li>
 *   <li>{@link #COMPLETED}：正常结束。</li>
 *   <li>{@link #FAILED}：因错误异常结束。</li>
 *   <li>{@link #ARCHIVED}：已归档，用于知识库问答会话。</li>
 * </ul>
 */
public enum SessionStatus {
    /** 已创建：题目已生成并落库，尚未开始作答 */
    CREATED,
    /** 进行中：已开始作答 */
    IN_PROGRESS,
    /** 已暂停：会话中断，可恢复为进行中 */
    PAUSED,
    /** 已完成：正常结束 */
    COMPLETED,
    /** 异常结束：因错误终止 */
    FAILED,
    /** 已归档：知识库问答会话归档（问答流程允许从归档恢复为进行中） */
    ARCHIVED;

    /**
     * 是否为终态。
     * <p>终态表示会话不会再被业务流程自动推进，需要显式操作才会改变；
     * 注意知识库问答流程允许从归档状态重新恢复为进行中。
     *
     * @return 处于 {@link #COMPLETED}、{@link #FAILED} 或 {@link #ARCHIVED} 时返回 {@code true}
     */
    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == ARCHIVED;
    }

    /**
     * 是否为活跃态，即会话尚未结束。
     *
     * @return 处于 {@link #CREATED}、{@link #IN_PROGRESS} 或 {@link #PAUSED} 时返回 {@code true}
     */
    public boolean isActive() {
        return this == CREATED || this == IN_PROGRESS || this == PAUSED;
    }
}
