package com.manbo.infrastructure.async;

import com.manbo.common.constant.AsyncTaskStreamConstants;
import com.manbo.infrastructure.ai.port.AiUserContext;
import com.manbo.infrastructure.ai.runtime.AiUserScope;
import com.manbo.infrastructure.redis.RedisService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
public abstract class AbstractStreamProducer<T> {

    private final RedisService redisService;

    @Autowired(required = false)
    private AiUserContext aiUserContext;

    protected AbstractStreamProducer(RedisService redisService) {
        this.redisService = redisService;
    }

    protected boolean sendTask(T payload) {
        try {
            Map<String, String> message = new LinkedHashMap<>(buildMessage(payload));
            message.putIfAbsent(AsyncTaskStreamConstants.FIELD_USER_ID, String.valueOf(resolveEnqueueUserId()));

            String messageId = redisService.streamAdd(
                    streamKey(),
                    message,
                    AsyncTaskStreamConstants.STREAM_MAX_LEN
            );
            log.info("{}任务已发送到Stream: {}, messageId={}",
                    taskDisplayName(), payloadIdentifier(payload), messageId);
            return true;
        } catch (Exception e) {
            log.error("发送{}任务失败: {}", taskDisplayName(), payloadIdentifier(payload), e);
            onSendFailed(payload, "任务入队失败");
            return false;
        }
    }

    private long resolveEnqueueUserId() {
        Long scoped = AiUserScope.currentUserId();
        if (scoped != null) {
            return scoped;
        }
        if (aiUserContext != null) {
            try {
                Long uid = aiUserContext.currentUserId();
                if (uid != null && uid > 0) {
                    return uid;
                }
            } catch (Exception ignored) {
                // 定时恢复调度器等无登录上下文场景，回落到 SYSTEM 身份 (0L)
            }
        }
        return AiUserContext.SYSTEM_OWNER_KEY;
    }

    protected String truncateError(String error) {
        if (error == null) {
            return null;
        }
        return error.length() > 500 ? error.substring(0, 500) : error;
    }

    protected abstract String taskDisplayName();

    protected abstract String streamKey();

    protected abstract Map<String, String> buildMessage(T payload);

    protected abstract String payloadIdentifier(T payload);

    protected abstract void onSendFailed(T payload, String error);
}
