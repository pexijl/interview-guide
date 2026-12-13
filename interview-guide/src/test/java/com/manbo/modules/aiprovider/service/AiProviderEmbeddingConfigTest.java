package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiProtocol;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.config.AiProviderProperties;
import com.manbo.infrastructure.config.AiProviderProperties.Provider;
import com.manbo.modules.aiprovider.dto.AiModelDTO;
import com.manbo.modules.aiprovider.dto.CreateAiModelRequest;
import com.manbo.modules.aiprovider.model.*;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import com.manbo.modules.aiprovider.repository.UserAiPreferenceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("AiProviderEmbeddingConfigTest 测试：向量模型配置与创建")
class AiProviderEmbeddingConfigTest {

    @Mock
    private AiModelRepository modelRepository;
    @Mock
    private AiProviderConfigRepository providerConfigRepository;
    @Mock
    private UserAiPreferenceRepository preferenceRepository;
    @Mock
    private CurrentUserContext currentUserContext;

    private AiModelConfigService modelService;

    @BeforeEach
    void setUp() {
        AiProviderProperties properties = new AiProviderProperties();
        properties.setEmbeddingDimensions(1024);
        AiConfigValidator validator = new AiConfigValidator(properties, host -> new InetAddress[0]);
        modelService = new AiModelConfigService(
                modelRepository, providerConfigRepository, preferenceRepository,
                validator, currentUserContext);
    }

    @ParameterizedTest
    @ValueSource(strings = {"qwen3-embedding-0.6b", "Qwen/Qwen3-Embedding-8B", "glm-vector-deployment"})
    @DisplayName("配置模式：任意系列名/别名，只要配了向量模型名即视为支持向量")
    void propertiesSupportEmbeddingRegardlessOfName(String model) {
        Provider config = new Provider();
        config.setEmbeddingModel(model);

        assertTrue(config.supportsEmbedding());
        assertEquals(model, config.getEmbeddingModel());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("配置模式：向量模型名为 null/空/空白时不支持向量")
    void propertiesRejectBlankEmbeddingModel(String model) {
        Provider config = new Provider();
        config.setEmbeddingModel(model);

        assertFalse(config.supportsEmbedding());
    }

    @ParameterizedTest
    @ValueSource(strings = {"qwen3-embedding-0.6b", "Qwen/Qwen3-Embedding-8B", "glm-vector-deployment"})
    @DisplayName("DB 模式：任意系列名/别名均可创建为 EMBEDDING 模型并保留原名与维度")
    void createEmbeddingModelKeepsOriginalName(String model) {
        stubProvider(AiScope.SYSTEM, null, AiProtocol.OPENAI_EMBEDDINGS);
        stubSave();

        AiModelDTO dto = modelService.createModel(embeddingRequest(model, Map.of("dimensions", 1024)));

        assertEquals(model, dto.modelName());
        assertEquals(AiModelType.EMBEDDING, dto.modelType());
        assertEquals(1024, dto.defaultParams().get("dimensions"));
    }

    @Test
    @DisplayName("DB 模式：向量维度非正整数被拒绝，与模型名无关")
    void rejectInvalidEmbeddingDimensions() {
        stubProvider(AiScope.SYSTEM, null, AiProtocol.OPENAI_EMBEDDINGS);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> modelService.createModel(
                        embeddingRequest("qwen3-embedding-0.6b", Map.of("dimensions", 0))));

        assertTrue(ex.getMessage().contains("dimensions 必须为正整数"));
        verify(modelRepository, never()).save(any());
    }

    @Test
    @DisplayName("DB 模式：向量维度与向量库固定维度不兼容时拒绝")
    void rejectIncompatibleEmbeddingDimensions() {
        stubProvider(AiScope.SYSTEM, null, AiProtocol.OPENAI_EMBEDDINGS);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> modelService.createModel(
                        embeddingRequest("glm-vector-deployment", Map.of("dimensions", 768))));

        assertTrue(ex.getMessage().contains("不兼容"));
        verify(modelRepository, never()).save(any());
    }

    @Test
    @DisplayName("DB 模式：名字含 embedding 字样的模型按 modelType=CHAT 落库，不被名称误判")
    void chatModelNamedEmbeddingStaysChat() {
        stubProvider(AiScope.SYSTEM, null, AiProtocol.OPENAI_CHAT_COMPLETIONS);
        stubSave();

        CreateAiModelRequest request = new CreateAiModelRequest(
                1L, "qwen3-embedding-0.6b", "名字带 embedding 的对话模型", AiModelType.CHAT,
                AiProtocol.OPENAI_CHAT_COMPLETIONS.name(), null, null,
                Map.of(), Map.of("temperature", 0.2), true, false, 100);

        AiModelDTO dto = modelService.createModel(request);

        assertEquals(AiModelType.CHAT, dto.modelType());
        assertEquals("qwen3-embedding-0.6b", dto.modelName());
    }

    @Test
    @DisplayName("DB 模式：EMBEDDING 模型不接受 USER 作用域，与模型名无关")
    void rejectUserScopeEmbeddingModel() {
        stubProvider(AiScope.USER, 100L, AiProtocol.OPENAI_EMBEDDINGS);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> modelService.createModel(
                        embeddingRequest("glm-vector-deployment", Map.of("dimensions", 1024))));

        assertTrue(ex.getMessage().contains("仅允许 SYSTEM 管理员维护"));
        verify(modelRepository, never()).save(any());
    }

    private void stubProvider(AiScope scope, Long ownerUserId, AiProtocol protocol) {
        AiProviderConfig provider = new AiProviderConfig();
        provider.setId(1L);
        provider.setScope(scope);
        provider.setOwnerUserId(ownerUserId);
        provider.setDefaultProtocol(protocol.name());
        provider.setSupportedProtocols(List.of(protocol.name()));
        when(providerConfigRepository.findById(1L)).thenReturn(Optional.of(provider));
        when(currentUserContext.currentUserId()).thenReturn(100L);
        when(currentUserContext.isAdmin()).thenReturn(scope == AiScope.SYSTEM);
        when(modelRepository.existsDuplicateModel(eq(1L), any(), eq(protocol.name()), isNull()))
                .thenReturn(false);
    }

    private void stubSave() {
        when(modelRepository.save(any(AiModel.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private CreateAiModelRequest embeddingRequest(String model, Map<String, Object> defaultParams) {
        return new CreateAiModelRequest(
                1L, model, "向量模型-" + model, AiModelType.EMBEDDING,
                AiProtocol.OPENAI_EMBEDDINGS.name(), null, null,
                Map.of(), defaultParams, true, false, 100);
    }
}
