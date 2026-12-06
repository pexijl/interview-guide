package com.manbo.modules.voiceinterview.service;

import com.manbo.common.model.AsyncTaskStatus;
import com.manbo.modules.aiprovider.service.CurrentUserContext;
import com.manbo.modules.voiceinterview.config.VoiceInterviewProperties;
import com.manbo.modules.voiceinterview.model.VoiceInterviewSession;
import com.manbo.modules.voiceinterview.model.VoiceInterviewSessionStatus;
import com.manbo.modules.voiceinterview.repository.VoiceInterviewEvaluationRepository;
import com.manbo.modules.voiceinterview.repository.VoiceInterviewMessageRepository;
import com.manbo.modules.voiceinterview.repository.VoiceInterviewSessionRepository;
import com.manbo.modules.voiceinterview.stream.VoiceEvaluateStreamProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("语音评估任务恢复")
class VoiceInterviewEvaluationRecoveryTest {

    @Mock
    private CurrentUserContext currentUserContext;
    @Mock
    private VoiceInterviewSessionRepository sessionRepository;

    @Mock
    private VoiceInterviewMessageRepository messageRepository;

    @Mock
    private VoiceInterviewEvaluationRepository evaluationRepository;

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private VoiceInterviewProperties properties;

    @Mock
    private VoiceEvaluateStreamProducer voiceEvaluateStreamProducer;

    @Mock
    private RBucket<VoiceInterviewSession> sessionBucket;

    private VoiceInterviewService voiceInterviewService;

    @BeforeEach
    void setUp() {
        voiceInterviewService = new VoiceInterviewService(
                currentUserContext,
                sessionRepository,
                messageRepository,
                evaluationRepository,
                redissonClient,
                properties,
                voiceEvaluateStreamProducer
        );
        lenient().when(redissonClient.<VoiceInterviewSession>getBucket(anyString())).thenReturn(sessionBucket);
    }

    @Test
    @DisplayName("WebSocket 异常断开结束会话后也应投递评估任务")
    void shouldEnqueueEvaluationAfterDisconnectEndsSession() {
        VoiceInterviewSession session = inProgressSession(1L);
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));

        voiceInterviewService.endSessionIfInProgress("1");

        assertThat(session.getStatus()).isEqualTo(VoiceInterviewSessionStatus.COMPLETED);
        assertThat(session.getEvaluateStatus()).isEqualTo(AsyncTaskStatus.PENDING);
        verify(voiceEvaluateStreamProducer).sendEvaluateTask("1");
    }

    @Test
    @DisplayName("定时结束超时会话后应投递评估任务")
    void shouldEnqueueEvaluationAfterCleaningStaleInterview() {
        VoiceInterviewSession session = inProgressSession(2L);
        when(sessionRepository.findByStatusAndStartTimeBefore(
                eq(VoiceInterviewSessionStatus.IN_PROGRESS),
                any(LocalDateTime.class)
        )).thenReturn(List.of(session));
        stubNoStaleEvaluations();

        int cleaned = voiceInterviewService.cleanupStaleSessions();

        assertThat(cleaned).isEqualTo(1);
        verify(voiceEvaluateStreamProducer).sendEvaluateTask("2");
    }

    @Test
    @DisplayName("长时间停留在 PENDING 的评估应自动重新投递")
    void shouldRequeueStalePendingEvaluation() {
        VoiceInterviewSession session = VoiceInterviewSession.builder()
                .id(3L)
                .status(VoiceInterviewSessionStatus.COMPLETED)
                .evaluateStatus(AsyncTaskStatus.PENDING)
                .updatedAt(LocalDateTime.now().minusMinutes(10))
                .build();
        when(sessionRepository.findByStatusAndStartTimeBefore(
                eq(VoiceInterviewSessionStatus.IN_PROGRESS),
                any(LocalDateTime.class)
        )).thenReturn(List.of());
        when(sessionRepository.findByEvaluateStatusAndUpdatedAtBefore(
                eq(AsyncTaskStatus.PENDING),
                any(LocalDateTime.class)
        )).thenReturn(List.of(session));
        when(sessionRepository.findByEvaluateStatusAndUpdatedAtBefore(
                eq(AsyncTaskStatus.PROCESSING),
                any(LocalDateTime.class)
        )).thenReturn(List.of());

        int cleaned = voiceInterviewService.cleanupStaleSessions();

        assertThat(cleaned).isEqualTo(1);
        verify(voiceEvaluateStreamProducer).sendEvaluateTask("3");
    }

    @Test
    @DisplayName("评估状态更新后应清除会话缓存")
    void shouldInvalidateSessionCacheAfterEvaluationStatusChanges() {
        VoiceInterviewSession session = VoiceInterviewSession.builder()
                .id(4L)
                .evaluateStatus(AsyncTaskStatus.PENDING)
                .build();
        when(sessionRepository.findById(4L)).thenReturn(Optional.of(session));

        voiceInterviewService.updateEvaluateStatus(4L, AsyncTaskStatus.COMPLETED, null);

        assertThat(session.getEvaluateStatus()).isEqualTo(AsyncTaskStatus.COMPLETED);
        verify(sessionBucket).delete();
    }

    @Test
    @DisplayName("PENDING 评估应在三分钟后进入自动恢复范围")
    void shouldUseThreeMinutePendingRecoveryThreshold() {
        when(sessionRepository.findByStatusAndStartTimeBefore(
                eq(VoiceInterviewSessionStatus.IN_PROGRESS),
                any(LocalDateTime.class)
        )).thenReturn(List.of());
        stubNoStaleEvaluations();
        ArgumentCaptor<LocalDateTime> thresholdCaptor =
                ArgumentCaptor.forClass(LocalDateTime.class);

        voiceInterviewService.cleanupStaleSessions();

        verify(sessionRepository).findByEvaluateStatusAndUpdatedAtBefore(
                eq(AsyncTaskStatus.PENDING),
                thresholdCaptor.capture()
        );
        long thresholdAgeMinutes = Duration.between(
                thresholdCaptor.getValue(),
                LocalDateTime.now()
        ).toMinutes();
        assertThat(thresholdAgeMinutes).isEqualTo(3);
    }

    private VoiceInterviewSession inProgressSession(Long sessionId) {
        return VoiceInterviewSession.builder()
                .id(sessionId)
                .status(VoiceInterviewSessionStatus.IN_PROGRESS)
                .startTime(LocalDateTime.now().minusMinutes(5))
                .build();
    }

    private void stubNoStaleEvaluations() {
        when(sessionRepository.findByEvaluateStatusAndUpdatedAtBefore(
                eq(AsyncTaskStatus.PENDING),
                any(LocalDateTime.class)
        )).thenReturn(List.of());
        when(sessionRepository.findByEvaluateStatusAndUpdatedAtBefore(
                eq(AsyncTaskStatus.PROCESSING),
                any(LocalDateTime.class)
        )).thenReturn(List.of());
    }
}
