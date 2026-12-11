package com.manbo.modules.voiceinterview.controller;

import com.manbo.common.api.Result;
import com.manbo.common.model.AsyncTaskStatus;
import com.manbo.modules.voiceinterview.dto.VoiceEvaluationStatusDTO;
import com.manbo.modules.voiceinterview.model.VoiceInterviewSession;
import com.manbo.modules.voiceinterview.stream.VoiceEvaluateStreamProducer;
import com.manbo.modules.voiceinterview.service.VoiceInterviewEvaluationService;
import com.manbo.modules.voiceinterview.service.VoiceInterviewService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("语音评估接口")
class VoiceInterviewControllerEvaluationTest {

    @Mock
    private VoiceInterviewService voiceInterviewService;

    @Mock
    private VoiceInterviewEvaluationService evaluationService;

    @Mock
    private VoiceEvaluateStreamProducer voiceEvaluateStreamProducer;

    @InjectMocks
    private VoiceInterviewController controller;

    @Test
    @DisplayName("查询评估状态时应返回状态更新时间")
    void shouldExposeEvaluationStatusUpdatedAt() throws ReflectiveOperationException {
        LocalDateTime updatedAt = LocalDateTime.of(2026, 7, 27, 12, 30);
        VoiceInterviewSession session = VoiceInterviewSession.builder()
            .id(1L)
            .evaluateStatus(AsyncTaskStatus.PENDING)
            .updatedAt(updatedAt)
            .build();
        when(voiceInterviewService.getOwnedSessionOrThrow(1L)).thenReturn(session);

        Result<VoiceEvaluationStatusDTO> result = controller.getEvaluation(1L);

        Field field = VoiceEvaluationStatusDTO.class.getDeclaredField("evaluateStatusUpdatedAt");
        field.setAccessible(true);
        assertThat(field.get(result.getData())).isEqualTo(updatedAt);
    }

    @Test
    @DisplayName("用户对 PENDING 评估重新生成时应真实重新投递")
    void shouldRequeuePendingEvaluationOnExplicitRetry() {
        VoiceInterviewSession session = VoiceInterviewSession.builder()
            .id(2L)
            .evaluateStatus(AsyncTaskStatus.PENDING)
            .build();
        when(voiceInterviewService.getOwnedSessionOrThrow(2L)).thenReturn(session);

        Result<VoiceEvaluationStatusDTO> result = controller.generateEvaluation(2L, false);

        assertThat(result.getData().getEvaluateStatus()).isEqualTo(AsyncTaskStatus.PENDING.name());
        verify(voiceInterviewService).triggerEvaluation(2L);
    }

    @Test
    @DisplayName("已完成评估在 force 时应重新投递")
    void shouldRequeueCompletedEvaluationWhenForce() {
        VoiceInterviewSession session = VoiceInterviewSession.builder()
            .id(3L)
            .evaluateStatus(AsyncTaskStatus.COMPLETED)
            .build();
        when(voiceInterviewService.getOwnedSessionOrThrow(3L)).thenReturn(session);

        Result<VoiceEvaluationStatusDTO> result = controller.generateEvaluation(3L, true);

        assertThat(result.getData().getEvaluateStatus()).isEqualTo(AsyncTaskStatus.PENDING.name());
        verify(voiceInterviewService).triggerEvaluation(3L);
    }
}
