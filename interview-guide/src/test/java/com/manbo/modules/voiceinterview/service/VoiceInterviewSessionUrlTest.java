package com.manbo.modules.voiceinterview.service;

import com.manbo.modules.auth.security.ResourceOwnershipGuard;
import com.manbo.modules.voiceinterview.model.VoiceInterviewSession;
import com.manbo.modules.voiceinterview.model.VoiceInterviewSessionStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VoiceInterviewSessionUrlTest {

    @Mock
    private RedissonClient redissonClient;
    @Mock
    private RBucket<VoiceInterviewSession> bucket;
    @Mock
    private ResourceOwnershipGuard ownershipGuard;
    @InjectMocks
    private VoiceInterviewService service;

    @Test
    @DisplayName("会话返回相对 WebSocket 路径，不绑定后端主机和 HTTP 协议")
    void returnsDeploymentIndependentSocketPath() {
        when(redissonClient.<VoiceInterviewSession>getBucket(anyString())).thenReturn(bucket);
        doNothing()
                .when(ownershipGuard)
                .assertOwnerOrAdmin(nullable(String.class), anyString());
        when(bucket.get()).thenReturn(VoiceInterviewSession.builder()
                .id(42L)
                .currentPhase(VoiceInterviewSession.InterviewPhase.TECH)
                .status(VoiceInterviewSessionStatus.IN_PROGRESS)
                .build());

        assertThat(service.getSessionDTO(42L).getWebSocketUrl())
                .isEqualTo("/ws/voice-interview/42");
    }
}
