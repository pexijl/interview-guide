package com.manbo.modules.knowledgebase.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.redis.RedisService;
import com.manbo.modules.auth.security.ResourceOwnershipGuard;
import com.manbo.modules.knowledgebase.config.KnowledgeBaseQueryProperties;
import com.manbo.modules.knowledgebase.mapper.KnowledgeBaseMapper;
import com.manbo.modules.knowledgebase.mapper.RagChatMapper;
import com.manbo.modules.knowledgebase.model.KnowledgeBase;
import com.manbo.modules.knowledgebase.model.RagChatMessage;
import com.manbo.modules.knowledgebase.model.RagChatSession;
import com.manbo.modules.knowledgebase.repository.KnowledgeBaseRepository;
import com.manbo.modules.knowledgebase.repository.RagChatMessageRepository;
import com.manbo.modules.knowledgebase.repository.RagChatSessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("RAG 会话服务核心边界测试")
class RagChatSessionServiceTest {

    @Mock private RagChatSessionRepository sessionRepository;
    @Mock private RagChatMessageRepository messageRepository;
    @Mock private KnowledgeBaseRepository knowledgeBaseRepository;
    @Mock private RagChatMapper ragChatMapper;
    @Mock private KnowledgeBaseMapper knowledgeBaseMapper;
    @Mock private ResourceOwnershipGuard ownershipGuard;
    @Mock private KnowledgeBaseListService kbListService;
    @Mock private RedisService redisService;
    @Mock private KnowledgeBaseVectorService vectorService;

    private RagChatSessionService service;

    @BeforeEach
    void setUp() {
        KnowledgeBaseQueryProperties props = new KnowledgeBaseQueryProperties();
        service = new RagChatSessionService(
                sessionRepository, messageRepository, knowledgeBaseRepository,
                ragChatMapper, knowledgeBaseMapper, props, ownershipGuard, kbListService,
                redisService, vectorService, new ObjectMapper());
    }

    @Test
    @DisplayName("同一会话并发提问应被 Redis 令牌互斥拦截")
    void shouldRejectConcurrentStreamOnSameSession() {
        RagChatSession session = new RagChatSession();
        session.setId(1L);
        session.setUserId(100L);
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(session));
        when(redisService.tryAcquireToken(eq("rag:chat:session:stream:1"), anyString(), any(Duration.class)))
                .thenReturn(false);

        assertThatThrownBy(() -> service.acquireSessionStreamToken(1L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.RATE_LIMIT_EXCEEDED.getCode());
    }

    @Test
    @DisplayName("首轮提问应自动用问题前 24 字更新默认标题并仅查询 COMPLETED 历史")
    void shouldAutoRenameDefaultTitleOnFirstQuestion() {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(10L);
        kb.setName("Java 面试手册");

        RagChatSession session = new RagChatSession();
        session.setId(1L);
        session.setUserId(100L);
        session.setTitle("Java 面试手册");
        session.setKnowledgeBases(Set.of(kb));

        when(sessionRepository.findByIdWithKnowledgeBases(1L)).thenReturn(Optional.of(session));
        when(messageRepository.findTopBySessionIdOrderByMessageOrderDesc(1L)).thenReturn(Optional.empty());
        when(messageRepository.findRecentBySessionIdAndStatus(eq(1L), eq(RagChatMessage.MessageStatus.COMPLETED), any()))
                .thenReturn(List.of());
        when(messageRepository.save(any(RagChatMessage.class))).thenAnswer(inv -> {
            RagChatMessage m = inv.getArgument(0);
            if (m.getId() == null) m.setId(99L);
            return m;
        });

        var ctx = service.prepareStreamContext(1L, "HashMap 链表什么时候会转换成红黑树？为什么要设 8 和 64？");

        assertThat(ctx.updatedTitle()).isEqualTo("HashMap 链表什么时候会转换成红黑树？为什…");
        assertThat(session.getTitle()).isEqualTo(ctx.updatedTitle());
        verify(vectorService).validateAndResolveEmbeddingModelId(anyList());
    }
}
