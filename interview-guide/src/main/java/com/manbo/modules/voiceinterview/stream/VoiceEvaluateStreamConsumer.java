package com.manbo.modules.voiceinterview.stream;

import com.manbo.common.constant.AsyncTaskStreamConstants;
import com.manbo.common.model.AsyncTaskStatus;
import com.manbo.infrastructure.async.AbstractStreamConsumer;
import com.manbo.infrastructure.redis.RedisService;
import com.manbo.modules.voiceinterview.repository.VoiceInterviewSessionRepository;
import com.manbo.modules.voiceinterview.service.VoiceInterviewEvaluationService;
import com.manbo.modules.voiceinterview.service.VoiceInterviewService;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.stream.StreamMessageId;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 语音面试评估 Stream 消费者
 */
@Slf4j
@Component
public class VoiceEvaluateStreamConsumer extends AbstractStreamConsumer<VoiceEvaluateStreamConsumer.VoiceEvaluatePayload> {

    private final VoiceInterviewService voiceInterviewService;
    private final VoiceInterviewEvaluationService evaluationService;
    private final VoiceInterviewSessionRepository sessionRepository;

    public VoiceEvaluateStreamConsumer(
            RedisService redisService,
            VoiceInterviewService voiceInterviewService,
            VoiceInterviewEvaluationService evaluationService,
            VoiceInterviewSessionRepository sessionRepository
    ) {
        super(redisService);
        this.voiceInterviewService = voiceInterviewService;
        this.evaluationService = evaluationService;
        this.sessionRepository = sessionRepository;
    }

    @Override
    protected String taskDisplayName() {
        return "语音面试评估";
    }

    @Override
    protected String streamKey() {
        return AsyncTaskStreamConstants.VOICE_EVALUATE_STREAM_KEY;
    }

    @Override
    protected String groupName() {
        return AsyncTaskStreamConstants.VOICE_EVALUATE_GROUP_NAME;
    }

    @Override
    protected String consumerPrefix() {
        return AsyncTaskStreamConstants.VOICE_EVALUATE_CONSUMER_PREFIX;
    }

    @Override
    protected String threadName() {
        return "voice-evaluate-consumer";
    }

    @Override
    protected VoiceEvaluatePayload parsePayload(StreamMessageId messageId, Map<String, String> data) {
        String sessionId = data.get(AsyncTaskStreamConstants.FIELD_VOICE_SESSION_ID);
        if (sessionId == null) {
            log.warn("消息格式错误，跳过: messageId={}", messageId);
            return null;
        }
        return new VoiceEvaluatePayload(Long.parseLong(sessionId));
    }

    @Override
    protected String payloadIdentifier(VoiceEvaluatePayload payload) {
        return "voiceSessionId=" + payload.sessionId();
    }

    @Override
    protected int workerConcurrency() {
        return 3;
    }

    @Override
    protected boolean shouldSkip(VoiceEvaluatePayload payload) {
        return sessionRepository.findById(payload.sessionId())
                .map(session -> session.getEvaluateStatus() == AsyncTaskStatus.COMPLETED
                        || session.getEvaluateStatus() == AsyncTaskStatus.PROCESSING)
                .orElse(true);
    }

    @Override
    protected boolean tryMarkProcessing(VoiceEvaluatePayload payload) {
        return sessionRepository.claimForEvaluation(payload.sessionId()) > 0;
    }

    @Override
    protected void markProcessing(VoiceEvaluatePayload payload) {
        voiceInterviewService.updateEvaluateStatus(
                payload.sessionId(), AsyncTaskStatus.PROCESSING, null);
    }

    @Override
    protected void processBusiness(VoiceEvaluatePayload payload) {
        Long sessionId = payload.sessionId();
        if (!sessionRepository.existsById(sessionId)) {
            log.warn("语音面试会话已被删除，跳过评估任务: sessionId={}", sessionId);
            return;
        }
        evaluationService.generateEvaluation(sessionId);
        log.info("语音面试评估完成: sessionId={}", sessionId);
    }

    @Override
    protected void markCompleted(VoiceEvaluatePayload payload) {
        voiceInterviewService.updateEvaluateStatus(
                payload.sessionId(), AsyncTaskStatus.COMPLETED, null);
    }

    @Override
    protected void markFailed(VoiceEvaluatePayload payload, String error) {
        voiceInterviewService.updateEvaluateStatus(
                payload.sessionId(), AsyncTaskStatus.FAILED, error);
    }

    @Override
    protected void retryMessage(VoiceEvaluatePayload payload, int retryCount) {
        Long sessionId = payload.sessionId();
        try {
            voiceInterviewService.updateEvaluateStatus(sessionId, AsyncTaskStatus.PENDING, null);
            Map<String, String> message = Map.of(
                    AsyncTaskStreamConstants.FIELD_VOICE_SESSION_ID, sessionId.toString(),
                    AsyncTaskStreamConstants.FIELD_RETRY_COUNT, String.valueOf(retryCount)
            );

            streamAddWithCurrentUser(
                    AsyncTaskStreamConstants.VOICE_EVALUATE_STREAM_KEY,
                    message
            );
            log.info("语音面试评估任务已重新入队: sessionId={}, retryCount={}", sessionId, retryCount);
        } catch (Exception e) {
            log.error("重试入队失败: sessionId={}, error={}", sessionId, e.getMessage(), e);
            voiceInterviewService.updateEvaluateStatus(
                    sessionId, AsyncTaskStatus.FAILED, truncateError("重试入队失败: " + e.getMessage()));
        }
    }

    record VoiceEvaluatePayload(Long sessionId) {
    }
}
