package com.manbo.common.transaction;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * 显式事务边界执行器。
 *
 * <p>用于将 DB 读写收窄到小范围事务内（避免将远程 IO 留在事务中），
 * 并彻底脱离 AOP 代理依赖。
 */
@Slf4j
@Component
public class TransactionalExecutor {

    /**
     * 事务操作
     */
    private final TransactionOperations required;
    /**
     * 独立新事务操作
     */
    private final TransactionOperations requiresNew;
    /**
     * 只读事务操作
     */
    private final TransactionOperations readOnly;

    @Autowired
    public TransactionalExecutor(PlatformTransactionManager transactionManager) {
        Objects.requireNonNull(transactionManager, "transactionManager must not be null");

        TransactionTemplate requiredTemplate = new TransactionTemplate(transactionManager);
        requiredTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);

        TransactionTemplate requiresNewTemplate = new TransactionTemplate(transactionManager);
        requiresNewTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        TransactionTemplate readOnlyTemplate = new TransactionTemplate(transactionManager);
        readOnlyTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        readOnlyTemplate.setReadOnly(true);

        this.required = requiredTemplate;
        this.requiresNew = requiresNewTemplate;
        this.readOnly = readOnlyTemplate;
    }

    private TransactionalExecutor(
            TransactionOperations required,
            TransactionOperations requiresNew,
            TransactionOperations readOnly) {
        this.required = required;
        this.requiresNew = requiresNew;
        this.readOnly = readOnly;
    }

    /**
     * 供单元测试使用：不开启真实事务，直接透传执行 lambda。
     *
     * @return 事务执行器
     */
    public static TransactionalExecutor direct() {
        TransactionOperations noTx = TransactionOperations.withoutTransaction();
        return new TransactionalExecutor(noTx, noTx, noTx);
    }

    /**
     * 在当前事务中执行。
     *
     * @param action 要执行的操作
     */
    public void run(Runnable action) {
        Objects.requireNonNull(action, "action must not be null");
        required.executeWithoutResult(status -> action.run());
    }

    /**
     * 在当前事务中执行并返回结果。
     *
     * @param action 要执行的操作
     * @return 执行结果
     */
    public <T> T call(Supplier<T> action) {
        Objects.requireNonNull(action, "action must not be null");
        return required.execute(status -> action.get());
    }

    /**
     * 在独立新事务中执行。注意：若外层已持有事务，会同时占用两个数据库连接。
     *
     * @param action 要执行的操作
     */
    public void runRequiresNew(Runnable action) {
        Objects.requireNonNull(action, "action must not be null");
        warnIfNestedRequiresNew();
        requiresNew.executeWithoutResult(status -> action.run());
    }

    /**
     * 在独立新事务中执行并返回结果。注意：若外层已持有事务，会同时占用两个数据库连接。
     *
     * @param action 要执行的操作
     * @return 执行结果
     */
    public <T> T callRequiresNew(Supplier<T> action) {
        Objects.requireNonNull(action, "action must not be null");
        warnIfNestedRequiresNew();
        return requiresNew.execute(status -> action.get());
    }

    /**
     * 在只读事务中执行并返回结果。
     *
     * @param action 要执行的操作
     * @return 执行结果
     */
    public <T> T callReadOnly(Supplier<T> action) {
        Objects.requireNonNull(action, "action must not be null");
        return readOnly.execute(status -> action.get());
    }

    /**
     * 若当前存在活跃事务，则在提交成功后执行；否则立即执行。
     *
     * @param action 要执行的操作
     */
    public void afterCommit(Runnable action) {
        Objects.requireNonNull(action, "action must not be null");
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    /**
     * 如果当前存在活跃事务，则警告。
     */
    private void warnIfNestedRequiresNew() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            log.warn("在活跃事务内嵌套调用 REQUIRES_NEW，当前线程将同时持有两个数据库连接");
        }
    }
}