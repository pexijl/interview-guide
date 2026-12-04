package com.manbo.infrastructure.ai;

import com.manbo.common.exception.BusinessException;
import com.manbo.infrastructure.config.AiProviderProperties;
import com.manbo.infrastructure.config.AiProviderProperties.Provider;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.model.tool.ToolCallingManager;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AiProviderRegistryTest 测试: AI 提供商注册表")
class AiProviderRegistryTest {

    @Mock
    private AiProviderProperties properties;

    @Mock
    private ToolCallingManager toolCallingManager;

    private AiProviderRegistry registry;

    @BeforeEach
    void setUp() {
        // 4 参数便利构造器：仓库依赖传 null → isPropertiesFallbackMode() = true
        registry = new AiProviderRegistry(properties, toolCallingManager, ObservationRegistry.NOOP, null);
    }

    private Provider config(String model) {
        Provider p = new Provider();
        p.setBaseUrl("http://localhost:1234/v1");
        p.setApiKey("test-key");
        p.setModel(model);
        return p;
    }

    private void stubProviders(Map<String, Provider> providers) {
        when(properties.getProviders()).thenReturn(providers);
    }

    @Test
    @DisplayName("空白 providerId 抛出 IllegalArgumentException")
    void rejectsBlankProviderId() {
        assertThrows(IllegalArgumentException.class, () -> registry.getChatClient("  "));
    }

    @Nested
    @DisplayName("ChatClient 获取与缓存")
    class ChatClientBehavior {
        @Test
        @DisplayName("有效 providerId 返回非 null ChatClient")
        void returnsClientForValidProvider() {
            stubProviders(new LinkedHashMap<>(Map.of("test-provider", config("test-model"))));
            assertNotNull(registry.getChatClient("test-provider"));
        }

        @Test
        @DisplayName("同一 providerId 的 ChatClient 被缓存")
        void cachesClientPerProvider() {
            stubProviders(new LinkedHashMap<>(Map.of("test-provider", config("test-model"))));
            ChatClient first = registry.getChatClient("test-provider");
            ChatClient second = registry.getChatClient("test-provider");
            assertSame(first, second);
        }

        @Test
        @DisplayName("default / plain / voice 三种配方产出不同 ChatClient")
        void chatClientVariantsAreIsolated() {
            stubProviders(new LinkedHashMap<>(Map.of("test-provider", config("test-model"))));
            ChatClient def = registry.getChatClient("test-provider");
            ChatClient plain = registry.getPlainChatClient("test-provider");
            ChatClient voice = registry.getVoiceChatClient("test-provider");
            assertNotNull(def);
            assertNotNull(plain);
            assertNotNull(voice);
            assertNotSame(def, plain);
            assertNotSame(def, voice);
            assertNotSame(plain, voice);
        }

        @Test
        @DisplayName("未知 providerId 抛出 IllegalArgumentException")
        void rejectsUnknownProvider() {
            stubProviders(new LinkedHashMap<>());
            assertThrows(IllegalArgumentException.class, () -> registry.getChatClient("unknown"));
        }

        @Test
        @DisplayName("默认 ChatClient 走 properties.defaultProvider")
        void returnsDefaultClient() {
            stubProviders(new LinkedHashMap<>(Map.of("dashscope", config("qwen3.5-flash"))));
            when(properties.getDefaultProvider()).thenReturn("dashscope");
            assertNotNull(registry.getDefaultChatClient());
        }

        @Test
        @DisplayName("reload 后重新创建 ChatClient")
        void reloadRecreatesClient() {
            stubProviders(new LinkedHashMap<>(Map.of("test-provider", config("test-model"))));
            ChatClient before = registry.getChatClient("test-provider");
            registry.reload();
            ChatClient after = registry.getChatClient("test-provider");
            assertNotSame(before, after);
        }
    }

    @Nested
    @DisplayName("getChatClientOrDefault 回退逻辑")
    class DefaultFallback {
        @BeforeEach
        void setup() {
            Map<String, Provider> map = new LinkedHashMap<>();
            map.put("dashscope", config("qwen3.5-flash"));
            map.put("kimi", config("kimi-latest"));
            stubProviders(map);
            lenient().when(properties.getDefaultProvider()).thenReturn("dashscope");
        }

        @Test
        @DisplayName("显式 providerId 直接返回对应 client")
        void explicitProvider() {
            ChatClient client = registry.getChatClientOrDefault("kimi");
            assertSame(client, registry.getChatClient("kimi"));
        }

        @Test
        @DisplayName("null providerId 回退到默认")
        void nullFallback() {
            assertSame(registry.getChatClientOrDefault(null), registry.getChatClient("dashscope"));
        }

        @Test
        @DisplayName("空白 providerId 回退到默认")
        void blankFallback() {
            assertSame(registry.getChatClientOrDefault("   "), registry.getChatClient("dashscope"));
        }

        @Test
        @DisplayName("default 别名回退到默认")
        void defaultAliasFallback() {
            assertSame(registry.getChatClientOrDefault("default"), registry.getChatClient("dashscope"));
        }
    }

    @Nested
    @DisplayName("EmbeddingModel")
    class EmbeddingBehavior {
        private Provider embedConfig() {
            Provider p = config("qwen3-embedding-0.6b");
            p.setEmbeddingModel("qwen3-embedding-0.6b");
            p.setEmbeddingDimensions(3);
            return p;
        }

        @Test
        @DisplayName("配置了 embeddingModel 时返回 EmbeddingModel")
        void returnsEmbeddingModel() {
            stubProviders(new LinkedHashMap<>(Map.of("probe", embedConfig())));
            EmbeddingModel model = registry.getEmbeddingModel("probe");
            assertNotNull(model);
        }

        @Test
        @DisplayName("EmbeddingModel 按 provider 缓存")
        void cachesEmbeddingModel() {
            stubProviders(new LinkedHashMap<>(Map.of("probe", embedConfig())));
            EmbeddingModel first = registry.getEmbeddingModel("probe");
            EmbeddingModel second = registry.getEmbeddingModel("probe");
            assertSame(first, second);
        }

        @Test
        @DisplayName("未配置 embeddingModel 时抛出 BusinessException")
        void rejectsMissingEmbeddingModel() {
            stubProviders(new LinkedHashMap<>(Map.of("probe", config("chat-only"))));
            BusinessException ex = assertThrows(BusinessException.class, () -> registry.getEmbeddingModel("probe"));
            assertTrue(ex.getMessage().contains("Embedding"));
        }

        @Test
        @DisplayName("默认 EmbeddingModel 走 defaultEmbeddingProvider")
        void returnsDefaultEmbeddingModel() {
            stubProviders(new LinkedHashMap<>(Map.of("probe", embedConfig())));
            when(properties.getDefaultEmbeddingProvider()).thenReturn("probe");
            assertNotNull(registry.getDefaultEmbeddingModel());
        }

        @Test
        @DisplayName("未配置 defaultEmbeddingProvider 时回退到 defaultProvider")
        void defaultEmbeddingFallsBackToDefaultProvider() {
            stubProviders(new LinkedHashMap<>(Map.of("probe", embedConfig())));
            when(properties.getDefaultProvider()).thenReturn("probe");
            assertNotNull(registry.getDefaultEmbeddingModel());
        }
    }
}
