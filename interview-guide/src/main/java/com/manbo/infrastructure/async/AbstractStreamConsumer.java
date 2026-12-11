package com.manbo.infrastructure.async;

import com.manbo.common.constant.AsyncTaskStreamConstants;
import com.manbo.infrastructure.ai.runtime.AiUserScope;
import com.manbo.infrastructure.redis.RedisService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.stream.StreamMessageId;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
public abstract class AbstractStreamConsumer<T> {

    private final RedisService redisService;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private ExecutorService executorService;
    private ExecutorService workerExecutor;
    private Semaphore workerSemaphore;
    private String consumerName;

    protected AbstractStreamConsumer(RedisService redisService) {
        this.redisService = redisService;
    }

    @PostConstruct
    public void init() {
        this.consumerName = consumerPrefix() + UUID.randomUUID().toString().substring(0, 8);
        this.executorService = new ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(),
                r -> {
                    Thread t = new Thread(r, threadName());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy()
        );
        int concurrency = Math.max(1, workerConcurrency());
        if (concurrency > 1) {
            this.workerSemaphore = new Semaphore(concurrency);
            this.workerExecutor = Executors.newVirtualThreadPerTaskExecutor();
        }

        running.set(true);
        executorService.submit(this::startConsumer);
        log.info("{} consumer started: consumerName={}, concurrency={}",
                taskDisplayName(), consumerName, concurrency);
    }

    @PreDestroy
    public void shutdown() {
        running.set(false);
        if (executorService != null) {
            executorService.shutdown();
        }
        if (workerExecutor != null) {
            workerExecutor.shutdown();
        }
        log.info("{} consumer stopped: consumerName={}", taskDisplayName(), consumerName);
    }

    private void startConsumer() {
        try {
            redisService.createStreamGroup(streamKey(), groupName());
            log.info("Redis Stream group is ready: {}", groupName());
        } catch (Exception e) {
            log.warn("Failed to prepare Redis Stream group: groupName={}", groupName(), e);
        }

        consumeLoop();
    }

    private void consumeLoop() {
        int batchCount = workerExecutor != null
                ? Math.clamp(workerConcurrency(), 1, AsyncTaskStreamConstants.BATCH_SIZE)
                : AsyncTaskStreamConstants.BATCH_SIZE;
        while (running.get()) {
            try {
                redisService.streamConsumeMessages(
                        streamKey(),
                        groupName(),
                        consumerName,
                        batchCount,
                        AsyncTaskStreamConstants.POLL_INTERVAL_MS,
                        AsyncTaskStreamConstants.PENDING_IDLE_TIMEOUT_MS,
                        AsyncTaskStreamConstants.PENDING_CLAIM_BATCH_SIZE,
                        this::dispatchMessage
                );
            } catch (Exception e) {
                if (Thread.currentThread().isInterrupted()) {
                    log.info("Consumer thread interrupted");
                    break;
                }
                log.error("Failed to consume message", e);
            }
        }
    }

    private void dispatchMessage(StreamMessageId messageId, Map<String, String> data) {
        if (workerExecutor == null) {
            processMessage(messageId, data);
            return;
        }
        try {
            workerSemaphore.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        try {
            workerExecutor.submit(() -> {
                try {
                    processMessage(messageId, data);
                } finally {
                    workerSemaphore.release();
                }
            });
        } catch (RuntimeException e) {
            workerSemaphore.release();
            throw e;
        }
    }

    private void processMessage(StreamMessageId messageId, Map<String, String> data) {
        T payload;
        try {
            payload = parsePayload(messageId, data);
        } catch (Exception e) {
            Object fields = data == null ? null : data.keySet();
            log.warn("Failed to parse {} stream message, ack and discard: messageId={}, fields={}",
                    taskDisplayName(), messageId, fields, e);
            ackMessage(messageId);
            return;
        }

        if (payload == null) {
            ackMessage(messageId);
            return;
        }

        int retryCount = parseRetryCount(data);
        long taskUserId = parseUserId(data);
        log.info("Processing {} task: payload={}, userId={}, messageId={}, retryCount={}",
                taskDisplayName(), payloadIdentifier(payload), taskUserId, messageId, retryCount);

        // 在 AiUserScope 作用域内执行业务与重试，所有下游 AiGatewayService 自动命中该用户偏好/BYOK
        AiUserScope.runWithUserId(taskUserId, () -> {
            try {
                if (shouldSkip(payload)) {
                    ackMessage(messageId);
                    log.info("{} task skipped: {}", taskDisplayName(), payloadIdentifier(payload));
                    return;
                }
                if (!tryMarkProcessing(payload)) {
                    ackMessage(messageId);
                    log.info("{} task was not claimed: {}", taskDisplayName(), payloadIdentifier(payload));
                    return;
                }
                processBusiness(payload);
                markCompleted(payload);
                ackMessage(messageId);
                log.info("{} task completed: {}", taskDisplayName(), payloadIdentifier(payload));
            } catch (Exception e) {
                log.error("{} task failed: {}", taskDisplayName(), payloadIdentifier(payload), e);
                if (retryCount < AsyncTaskStreamConstants.MAX_RETRY_COUNT) {
                    retryMessage(payload, retryCount + 1);
                } else {
                    markFailed(payload, truncateError(
                            taskDisplayName() + " failed after retry " + retryCount
                    ));
                }
                ackMessage(messageId);
            }
        });
    }

    protected long parseUserId(Map<String, String> data) {
        if (data == null) {
            return com.manbo.infrastructure.ai.port.AiUserContext.SYSTEM_OWNER_KEY;
        }
        String raw = data.get(AsyncTaskStreamConstants.FIELD_USER_ID);
        return AiUserScope.parseUserIdOrSystem(raw);
    }

    /**
     * 供子类 retryMessage 重新入队时调用，自动继承当前 AiUserScope 中的 userId。
     */
    protected void streamAddWithCurrentUser(String streamKey, Map<String, String> fields) {
        Map<String, String> message = new java.util.LinkedHashMap<>(fields);
        Long currentUid = AiUserScope.currentUserId();
        message.putIfAbsent(
                AsyncTaskStreamConstants.FIELD_USER_ID,
                String.valueOf(currentUid != null ? currentUid : com.manbo.infrastructure.ai.port.AiUserContext.SYSTEM_OWNER_KEY)
        );
        redisService.streamAdd(streamKey, message, AsyncTaskStreamConstants.STREAM_MAX_LEN);
    }

    protected int parseRetryCount(Map<String, String> data) {
        if (data == null) {
            return 0;
        }
        try {
            return Integer.parseInt(data.getOrDefault(AsyncTaskStreamConstants.FIELD_RETRY_COUNT, "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    protected String truncateError(String error) {
        if (error == null) {
            return null;
        }
        return error.length() > 500 ? error.substring(0, 500) : error;
    }

    private void ackMessage(StreamMessageId messageId) {
        try {
            redisService.streamAck(streamKey(), groupName(), messageId);
        } catch (Exception e) {
            log.error("Failed to ack stream message: messageId={}", messageId, e);
        }
    }

    protected RedisService redisService() {
        return redisService;
    }

    protected abstract String taskDisplayName();

    protected abstract String streamKey();

    protected abstract String groupName();

    protected abstract String consumerPrefix();

    protected abstract String threadName();

    protected abstract T parsePayload(StreamMessageId messageId, Map<String, String> data);

    protected abstract String payloadIdentifier(T payload);

    protected boolean shouldSkip(T payload) {
        return false;
    }

    /**
     * 子类可覆写以开启有界并发消费（默认 1 保持单线程串行）。
     */
    protected int workerConcurrency() {
        return 1;
    }

    protected abstract void markProcessing(T payload);

    /**
     * 尝试领取任务。默认保持原有消费者的状态更新语义。
     */
    protected boolean tryMarkProcessing(T payload) {
        markProcessing(payload);
        return true;
    }

    protected abstract void processBusiness(T payload);

    protected abstract void markCompleted(T payload);

    protected abstract void markFailed(T payload, String error);

    protected abstract void retryMessage(T payload, int retryCount);
}
