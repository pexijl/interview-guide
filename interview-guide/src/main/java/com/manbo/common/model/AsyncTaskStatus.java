package com.manbo.common.model;

/**
 * 异步任务状态枚举
 */
public enum AsyncTaskStatus {
    PENDING, PROCESSING, COMPLETED, FAILED;

    /**
     * 终态：不会被下游再推进
     */
    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED;
    }

    /**
     * 在途：恢复调度器的候选
     */
    public boolean isInFlight() {
        return this == PENDING || this == PROCESSING;
    }
}
