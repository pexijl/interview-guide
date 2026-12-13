package com.manbo.modules.knowledgebase.stream;

import com.manbo.common.constant.AsyncTaskStreamConstants;
import com.manbo.infrastructure.redis.RedisService;
import com.manbo.modules.knowledgebase.repository.KnowledgeBaseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("向量化生产者消息瘦身测试")
class VectorizeStreamProducerTest {

  @Mock
  private RedisService redisService;
  @Mock
  private KnowledgeBaseRepository knowledgeBaseRepository;

  private VectorizeStreamProducer producer;

  @BeforeEach
  void setUp() {
    producer = new VectorizeStreamProducer(redisService, knowledgeBaseRepository);
  }

  @Test
  @DisplayName("Stream 消息只携带标识字段（kbId/retryCount/userId），不携带正文")
  void shouldSendIdOnlyMessage() {
    producer.sendVectorizeTask(42L);

    ArgumentCaptor<Map<String, String>> captor = captureStreamAdd();
    Map<String, String> message = captor.getValue();

    assertThat(message)
        .containsEntry(AsyncTaskStreamConstants.FIELD_KB_ID, "42")
        .containsEntry(AsyncTaskStreamConstants.FIELD_RETRY_COUNT, "0")
        // userId 由 AbstractStreamProducer 统一注入，消费端据此把 AI 调用归属到发起人；
        // 本用例无登录上下文，回落为系统身份(0)
        .containsEntry(AsyncTaskStreamConstants.FIELD_USER_ID, "0")
        .hasSize(3);

    // 关键不变量：消息里不得出现正文类字段，正文以数据库实体 + 对象存储为事实来源
    assertThat(message.keySet())
        .doesNotContain("content", "text", "chunk", "fileName", "document");
  }

  @Test
  @DisplayName("消息大小为常量级，与文档正文长度无关")
  void shouldKeepMessageSizeConstant() {
    producer.sendVectorizeTask(99L);

    ArgumentCaptor<Map<String, String>> captor = captureStreamAdd();
    int totalValueLength = captor.getValue().values().stream()
        .mapToInt(String::length).sum();
    assertThat(totalValueLength).isLessThan(32);
  }

  @SuppressWarnings("unchecked")
  private ArgumentCaptor<Map<String, String>> captureStreamAdd() {
    ArgumentCaptor<Map<String, String>> captor = ArgumentCaptor.forClass(Map.class);
    // 钉死目标 Stream 与裁剪长度：消息瘦身的同时不能发错队列
    verify(redisService).streamAdd(
        eq(AsyncTaskStreamConstants.KB_VECTORIZE_STREAM_KEY),
        captor.capture(),
        eq(AsyncTaskStreamConstants.STREAM_MAX_LEN));
    return captor;
  }
}
