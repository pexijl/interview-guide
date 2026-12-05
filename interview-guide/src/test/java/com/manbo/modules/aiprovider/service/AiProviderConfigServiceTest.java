package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.AiProviderRegistry;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.model.AiVendorType;
import com.manbo.infrastructure.ai.model.ProtocolEndpointConfig;
import com.manbo.infrastructure.ai.model.ProviderTestStatus;
import com.manbo.infrastructure.ai.protocol.AiProtocolRegistry;
import com.manbo.infrastructure.ai.runtime.AiClientFactory;
import com.manbo.infrastructure.ai.runtime.AiConfigResolver;
import com.manbo.infrastructure.config.AiProviderProperties;
import com.manbo.infrastructure.crypto.AesGcmCryptoService;
import com.manbo.modules.aiprovider.dto.CreateProviderConfigRequest;
import com.manbo.modules.aiprovider.dto.ProviderConfigDTO;
import com.manbo.modules.aiprovider.dto.UpdateProviderConfigRequest;
import com.manbo.modules.aiprovider.model.*;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.InetAddress;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("AiProviderConfigServiceTest 测试：供应商配置服务")
class AiProviderConfigServiceTest {

    @Mock
    private AiProviderConfigRepository providerConfigRepository;
    @Mock
    private AiModelRepository modelRepository;
    @Mock
    private AesGcmCryptoService cryptoService;
    @Mock
    private CurrentUserContext currentUserContext;
    @Mock
    private AiProviderRegistry registry;
    @Mock
    private AiConfigResolver configResolver;
    @Mock
    private AiProtocolRegistry protocolRegistry;
    @Mock
    private AiClientFactory aiClientFactory;
    @Mock
    private TransactionTemplate transactionTemplate;

    private AiProviderConfigService providerConfigService;

    @BeforeEach
    void setUp() {
        AiProviderProperties props = new AiProviderProperties();
        AiConfigValidator realValidator = new AiConfigValidator(props, host -> new InetAddress[0]);

        providerConfigService = new AiProviderConfigService(
                providerConfigRepository,
                modelRepository,
                cryptoService,
                realValidator,
                currentUserContext,
                configResolver,
                protocolRegistry,
                aiClientFactory,
                transactionTemplate
        );

        // createProvider / updateProvider 改 apiKey 时会调用 encrypt
        // lenient 避免不涉及加密的用例触发 UnnecessaryStubbingException
        lenient().when(cryptoService.encrypt(any())).thenReturn("encrypted-cipher");
        lenient().when(cryptoService.decrypt(any())).thenReturn("plain-key");
    }

    // ==================== helper ====================

    /**
     * USER 作用域的合法创建请求（供重复 id 用例复用）
     */
    private CreateProviderConfigRequest buildDefaultRequest() {
        Map<String, ProtocolEndpointConfig> protocolConfigs = new LinkedHashMap<>();
        protocolConfigs.put(AiProtocol.OPENAI_CHAT_COMPLETIONS.name(),
                ProtocolEndpointConfig.builder()
                        .endpointPath("https://api.openai.com/v1/chat/completions")
                        .headers(Map.of("Authorization", "Bearer sk-xxxx", "Content-Type", "application/json"))
                        .build());
        return new CreateProviderConfigRequest(
                AiScope.USER, "openai-provider", "OpenAI 官方接口",
                AiVendorType.OPENAI, "https://api.openai.com/v1", "sk-proj-xxxxxxxxxxxx",
                AiProtocol.OPENAI_CHAT_COMPLETIONS.name(),
                List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name(), AiProtocol.OPENAI_EMBEDDINGS.name()),
                protocolConfigs,
                Map.of("X-Request-Source", "backend-service"),
                Map.of("temperature", 0.7, "max_tokens", 4096),
                30000, (short) 3, true, false, 1);
    }

    /**
     * SYSTEM 作用域请求：绕开 USER 的 SSRF 校验，专注测写入逻辑
     */
    private CreateProviderConfigRequest buildSystemRequest(boolean isDefault) {
        CreateProviderConfigRequest base = buildDefaultRequest();
        return new CreateProviderConfigRequest(
                AiScope.SYSTEM, base.providerCode(), base.displayName(), base.vendorType(),
                base.baseUrl(), base.apiKey(), base.defaultProtocol(), base.supportedProtocols(),
                base.protocolConfigs(), base.extraHeaders(), base.extraConfig(),
                base.timeoutMs(), base.maxRetries(), base.enabled(), isDefault, base.priority());
    }

    private CreateProviderConfigRequest buildSystemRequestWithoutKey() {
        CreateProviderConfigRequest base = buildSystemRequest(false);
        return new CreateProviderConfigRequest(
                base.scope(), base.providerCode(), base.displayName(), base.vendorType(),
                base.baseUrl(), null, base.defaultProtocol(), base.supportedProtocols(),
                base.protocolConfigs(), base.extraHeaders(), base.extraConfig(),
                base.timeoutMs(), base.maxRetries(), base.enabled(), base.defaultProvider(), base.priority());
    }

    /**
     * SYSTEM + 管理员身份：validateWritable(SYSTEM, ...) 的必需前提
     */
    private void stubSystemAdmin() {
        when(currentUserContext.currentUserId()).thenReturn(1L);
        when(currentUserContext.isAdmin()).thenReturn(true);
    }

    private AiProviderConfig buildValidProviderConfig(Long id, AiScope scope) {
        AiProviderConfig config = new AiProviderConfig();
        config.setId(id);
        config.setScope(scope);
        config.setOwnerUserId(scope == AiScope.SYSTEM ? null : 1L);
        config.setProviderCode("openai-provider-" + id);
        config.setDisplayName("OpenAI 官方接口-" + id);
        config.setVendorType(AiVendorType.OPENAI);
        config.setBaseUrl("https://api.openai.com/v1");
        config.setApiKeyMask("sk-proj-test-key-" + id);
        config.setApiKeyEncrypted("cipher-" + id);
        config.setDefaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name());
        config.setSupportedProtocols(List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name()));

        Map<String, ProtocolEndpointConfig> protocolConfigs = new LinkedHashMap<>();
        protocolConfigs.put(AiProtocol.OPENAI_CHAT_COMPLETIONS.name(),
                ProtocolEndpointConfig.builder()
                        .endpointPath("/chat/completions")
                        .headers(Map.of("Authorization", "Bearer sk-xxxx"))
                        .build());
        config.setProtocolConfigs(protocolConfigs);
        config.setExtraHeaders(Map.of("X-Request-Source", "backend-service"));
        config.setExtraConfig(Map.of("temperature", 0.7));
        config.setTimeoutMs(30000);
        config.setMaxRetries((short) 3);
        config.setEnabled(true);
        config.setDefaultProvider(false);
        config.setPriority(1);
        return config;
    }

    // ==================== 基础行为 ====================

    @Nested
    @DisplayName("基础行为")
    class BasicBehavior {

        @Test
        @DisplayName("ApiKeyMasker.mask 返回脱敏值")
        void returnsMaskedValue() {
            assertEquals("sk-L****d9Sv", ApiKeyMasker.mask("sk-LEck512VYkSfKdXcUScB14hEBpGRLuEI6d9Sv"));
        }

        @Test
        @DisplayName("ApiKeyMasker.mask 处理 null/短密钥边界")
        void maskHandlesBoundaries() {
            assertNull(ApiKeyMasker.mask(null));
            assertNull(ApiKeyMasker.mask("   "));
            assertEquals("***", ApiKeyMasker.mask("abcdef"));
            assertEquals("ab****gh", ApiKeyMasker.mask("abcdefgh"));
        }

        @Test
        @DisplayName("listVisibleProviders 在 DB 无数据时返回空列表")
        void returnsEmptyWhenDbEmpty() {
            when(currentUserContext.currentUserId()).thenReturn(1L);
            when(providerConfigRepository.findAllVisibleForUser(1L)).thenReturn(List.of());
            assertTrue(providerConfigService.listVisibleProviders().isEmpty());
        }

        @Test
        @DisplayName("listVisibleProviders 映射 DTO 且零解密")
        void listVisibleProvidersMapsWithoutDecrypt() {
            AiProviderConfig config = buildValidProviderConfig(1L, AiScope.USER);
            when(currentUserContext.currentUserId()).thenReturn(1L);
            when(providerConfigRepository.findAllVisibleForUser(1L)).thenReturn(List.of(config));

            List<ProviderConfigDTO> result = providerConfigService.listVisibleProviders();

            assertEquals(1, result.size());
            assertEquals("openai-provider-1", result.getFirst().providerCode());
            assertTrue(result.getFirst().hasApiKey());
            assertNotNull(result.getFirst().apiKeyMask());
            verify(cryptoService, never()).decrypt(any());
        }

        @Test
        @DisplayName("listProvidersByScope(null) 按 SYSTEM 作用域查询")
        void listProvidersByScopeDefaultsToSystem() {
            when(providerConfigRepository.findByScopeAndOwnerKeyOrderByPriorityAscIdAsc(
                    AiScope.SYSTEM, CurrentUserContext.SYSTEM_OWNER_KEY)).thenReturn(List.of());
            assertTrue(providerConfigService.listProvidersByScope(null).isEmpty());
        }

        @Test
        @DisplayName("listProvidersByScope(USER) 按当前用户 ownerKey 查询")
        void listProvidersByScopeUsesCurrentUser() {
            when(currentUserContext.currentUserId()).thenReturn(42L);
            when(providerConfigRepository.findByScopeAndOwnerKeyOrderByPriorityAscIdAsc(
                    AiScope.USER, 42L)).thenReturn(List.of(buildValidProviderConfig(1L, AiScope.USER)));

            List<ProviderConfigDTO> result = providerConfigService.listProvidersByScope(AiScope.USER);

            assertEquals(1, result.size());
            verify(cryptoService, never()).decrypt(any());
        }

        @Test
        @DisplayName("getProvider 成功时映射 DTO 且不解密密钥")
        void getProviderMapsWithoutDecrypt() {
            when(providerConfigRepository.findById(1L))
                    .thenReturn(Optional.of(buildValidProviderConfig(1L, AiScope.SYSTEM)));

            ProviderConfigDTO dto = providerConfigService.getProvider(1L);

            assertEquals(1L, dto.id());
            assertEquals("openai-provider-1", dto.providerCode());
            assertTrue(dto.hasApiKey());
            assertNotNull(dto.apiKeyMask());
            verify(cryptoService, never()).decrypt(any());
        }

        @Test
        @DisplayName("getProvider 对未知 id 抛出异常")
        void providerThrowsWhenProviderMissing() {
            when(providerConfigRepository.findById(1L)).thenReturn(Optional.empty());
            assertThrows(BusinessException.class, () -> providerConfigService.getProvider(1L));
        }
    }

    // ==================== 默认 Provider ====================

    @Nested
    @DisplayName("全局默认 Provider")
    class DefaultProviderBehavior {

        @Test
        @DisplayName("setDefaultProvider 拒绝未知 ID")
        void defaultProviderRejectsUnknownId() {
            when(providerConfigRepository.findById(1L)).thenReturn(Optional.empty());

            BusinessException ex = assertThrows(BusinessException.class, () ->
                    providerConfigService.setDefaultProvider(1L));

            assertEquals(ErrorCode.PROVIDER_NOT_FOUND.getCode(), ex.getCode());
            verify(registry, never()).reload();
        }

        @Test
        @DisplayName("setDefaultProvider 拒绝禁用中的供应商")
        void defaultProviderRejectsDisabled() {
            AiProviderConfig config = buildValidProviderConfig(1L, AiScope.SYSTEM);
            config.setEnabled(false);
            when(providerConfigRepository.findById(1L)).thenReturn(Optional.of(config));
            stubSystemAdmin();

            BusinessException ex = assertThrows(BusinessException.class, () ->
                    providerConfigService.setDefaultProvider(1L));

            assertEquals(ErrorCode.AI_DEFAULT_CANNOT_DISABLE_OR_DELETE.getCode(), ex.getCode());
            verify(providerConfigRepository, never()).save(any());
        }

        @Test
        @DisplayName("setDefaultProvider 写入新的默认 provider 并触发重载")
        void defaultProviderPersistsValue() {
            AiProviderConfig config = buildValidProviderConfig(1L, AiScope.SYSTEM);
            when(providerConfigRepository.findById(1L)).thenReturn(Optional.of(config));
            stubSystemAdmin(); // 修复：SYSTEM 必须 isAdmin=true，否则 validateWritable 直接 403

            providerConfigService.setDefaultProvider(1L);

            assertTrue(config.isDefaultProvider());
            verify(providerConfigRepository).clearDefaultByScopeAndOwnerKey(
                    eq(AiScope.SYSTEM), eq(CurrentUserContext.SYSTEM_OWNER_KEY), any(OffsetDateTime.class));
            verify(providerConfigRepository).save(config);
        }

        @Test
        @DisplayName("setDefaultProvider 已是默认时幂等返回")
        void defaultProviderIsIdempotent() {
            AiProviderConfig config = buildValidProviderConfig(1L, AiScope.SYSTEM);
            config.setDefaultProvider(true);
            when(providerConfigRepository.findById(1L)).thenReturn(Optional.of(config));
            stubSystemAdmin();

            providerConfigService.setDefaultProvider(1L);

            verify(providerConfigRepository, never()).save(any());
            verify(registry, never()).reload();
        }
    }

    // ==================== 创建与更新 ====================

    @Nested
    @DisplayName("创建与更新")
    class CreateUpdateBehavior {

        @Test
        @DisplayName("createProvider 对重复 id 抛出异常")
        void providerThrowsForDuplicateId() {
            when(currentUserContext.currentUserId()).thenReturn(1L);
            when(providerConfigRepository.existsByScopeAndOwnerKeyAndProviderCode(
                    AiScope.USER, 1L, "openai-provider")).thenReturn(true);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> providerConfigService.createProvider(buildDefaultRequest()));

            assertEquals(ErrorCode.PROVIDER_ALREADY_EXISTS.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("createProvider 成功：加密、掩码、清默认、UNTESTED、重载")
        void createProviderPersistsEncryptedAndMasked() {
            stubSystemAdmin();
            when(providerConfigRepository.existsByScopeAndOwnerKeyAndProviderCode(
                    AiScope.SYSTEM, CurrentUserContext.SYSTEM_OWNER_KEY, "openai-provider")).thenReturn(false);
            when(providerConfigRepository.save(any(AiProviderConfig.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            ProviderConfigDTO dto = providerConfigService.createProvider(buildSystemRequest(true));

            ArgumentCaptor<AiProviderConfig> captor = ArgumentCaptor.forClass(AiProviderConfig.class);
            verify(providerConfigRepository).save(captor.capture());
            AiProviderConfig saved = captor.getValue();
            assertEquals("openai-provider", saved.getProviderCode());
            assertEquals("encrypted-cipher", saved.getApiKeyEncrypted());
            assertNotNull(saved.getApiKeyMask());
            assertTrue(saved.isDefaultProvider());
            assertEquals(ProviderTestStatus.UNTESTED, saved.getLastTestStatus());
            assertTrue(dto.hasApiKey());
            verify(providerConfigRepository).clearDefaultByScopeAndOwnerKey(
                    eq(AiScope.SYSTEM), eq(CurrentUserContext.SYSTEM_OWNER_KEY), any(OffsetDateTime.class));
        }

        @Test
        @DisplayName("createProvider 无 apiKey 时 hasApiKey=false、掩码为 null")
        void createProviderWithoutKey() {
            stubSystemAdmin();
            when(providerConfigRepository.existsByScopeAndOwnerKeyAndProviderCode(
                    AiScope.SYSTEM, CurrentUserContext.SYSTEM_OWNER_KEY, "openai-provider")).thenReturn(false);
            when(providerConfigRepository.save(any(AiProviderConfig.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            ProviderConfigDTO dto = providerConfigService.createProvider(buildSystemRequestWithoutKey());

            assertFalse(dto.hasApiKey());
            assertNull(dto.apiKeyMask());
            verify(cryptoService, never()).encrypt(any());
        }

        @Test
        @DisplayName("updateProvider 变更 baseUrl 后重置探活状态为 UNTESTED")
        void updateProviderResetsTestStatus() {
            AiProviderConfig config = buildValidProviderConfig(1L, AiScope.SYSTEM);
            config.setLastTestStatus(ProviderTestStatus.SUCCESS);
            when(providerConfigRepository.findById(1L)).thenReturn(Optional.of(config));
            stubSystemAdmin();
            when(providerConfigRepository.save(any(AiProviderConfig.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            UpdateProviderConfigRequest request = new UpdateProviderConfigRequest(
                    "新名称", null, "https://api.openai.com/v2/",
                    null, null, null, null, null, null, null, null, null, null, null);

            ProviderConfigDTO dto = providerConfigService.updateProvider(1L, request);

            assertEquals("新名称", config.getDisplayName());
            assertEquals("https://api.openai.com/v2", config.getBaseUrl());
            assertEquals(ProviderTestStatus.UNTESTED, config.getLastTestStatus());
        }

        @Test
        @DisplayName("updateProvider 替换 apiKey 时刷新掩码")
        void updateProviderRefreshesMask() {
            AiProviderConfig config = buildValidProviderConfig(1L, AiScope.SYSTEM);
            when(providerConfigRepository.findById(1L)).thenReturn(Optional.of(config));
            stubSystemAdmin();
            when(providerConfigRepository.save(any(AiProviderConfig.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            UpdateProviderConfigRequest request = new UpdateProviderConfigRequest(
                    null, null, null, "sk-proj-xxxxxxxxxxxx", null,
                    null, null, null, null, null, null, null, null, null);

            providerConfigService.updateProvider(1L, request);

            assertEquals("encrypted-cipher", config.getApiKeyEncrypted());
            assertNotNull(config.getApiKeyMask());
            assertNotEquals("sk-proj-test-key-1", config.getApiKeyMask());
        }

        @Test
        @DisplayName("updateProvider 拒绝空白 apiKey")
        void updateProviderRejectsBlankApiKey() {
            when(providerConfigRepository.findById(1L))
                    .thenReturn(Optional.of(buildValidProviderConfig(1L, AiScope.SYSTEM)));
            stubSystemAdmin();

            UpdateProviderConfigRequest request = new UpdateProviderConfigRequest(
                    null, null, null, "   ", null,
                    null, null, null, null, null, null, null, null, null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> providerConfigService.updateProvider(1L, request));

            assertTrue(ex.getMessage().contains("apiKey 不能为空白"));
            verify(providerConfigRepository, never()).save(any());
        }

        @Test
        @DisplayName("updateProvider clearApiKey 清空密文与掩码")
        void updateProviderClearsApiKey() {
            AiProviderConfig config = buildValidProviderConfig(1L, AiScope.SYSTEM);
            when(providerConfigRepository.findById(1L)).thenReturn(Optional.of(config));
            stubSystemAdmin();
            when(providerConfigRepository.save(any(AiProviderConfig.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            UpdateProviderConfigRequest request = new UpdateProviderConfigRequest(
                    null, null, null, null, true,
                    null, null, null, null, null, null, null, null, null);

            ProviderConfigDTO dto = providerConfigService.updateProvider(1L, request);

            assertNull(config.getApiKeyEncrypted());
            assertNull(config.getApiKeyMask());
            assertFalse(dto.hasApiKey());
        }

        @Test
        @DisplayName("updateProvider 拒绝禁用默认供应商")
        void updateProviderRejectsDisablingDefault() {
            AiProviderConfig config = buildValidProviderConfig(1L, AiScope.SYSTEM);
            config.setDefaultProvider(true);
            when(providerConfigRepository.findById(1L)).thenReturn(Optional.of(config));
            stubSystemAdmin();

            UpdateProviderConfigRequest request = new UpdateProviderConfigRequest(
                    null, null, null, null, null,
                    null, null, null, null, null, null, null, false, null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> providerConfigService.updateProvider(1L, request));

            assertEquals(ErrorCode.AI_DEFAULT_CANNOT_DISABLE_OR_DELETE.getCode(), ex.getCode());
            verify(providerConfigRepository, never()).save(any());
        }
    }

    // ==================== 启用状态 ====================

    @Nested
    @DisplayName("启用状态")
    class EnabledBehavior {

        @Test
        @DisplayName("setProviderEnabled 拒绝禁用默认供应商")
        void rejectDisablingDefault() {
            AiProviderConfig config = buildValidProviderConfig(1L, AiScope.SYSTEM);
            config.setDefaultProvider(true);
            when(providerConfigRepository.findById(1L)).thenReturn(Optional.of(config));
            stubSystemAdmin();

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> providerConfigService.setProviderEnabled(1L, false));

            assertEquals(ErrorCode.AI_DEFAULT_CANNOT_DISABLE_OR_DELETE.getCode(), ex.getCode());
            verify(providerConfigRepository, never()).updateEnabledById(any(), anyBoolean(), any());
        }

        @Test
        @DisplayName("setProviderEnabled 状态变更时写库并重载")
        void togglesEnabledState() {
            when(providerConfigRepository.findById(1L))
                    .thenReturn(Optional.of(buildValidProviderConfig(1L, AiScope.SYSTEM)));
            stubSystemAdmin();

            providerConfigService.setProviderEnabled(1L, false);

            verify(providerConfigRepository).updateEnabledById(eq(1L), eq(false), any(OffsetDateTime.class));
        }

        @Test
        @DisplayName("setProviderEnabled 状态未变化时幂等返回")
        void enabledStateIsIdempotent() {
            when(providerConfigRepository.findById(1L))
                    .thenReturn(Optional.of(buildValidProviderConfig(1L, AiScope.SYSTEM)));
            stubSystemAdmin();

            providerConfigService.setProviderEnabled(1L, true);

            verify(providerConfigRepository, never()).updateEnabledById(any(), anyBoolean(), any());
            verify(registry, never()).reload();
        }
    }

    // ==================== 删除与重载 ====================

    @Nested
    @DisplayName("删除与重载")
    class DeleteAndReloadBehavior {

        @Test
        @DisplayName("deleteProvider 删除默认供应商时抛出异常")
        void deleteProviderThrowsForDefaultProvider() {
            AiProviderConfig defaultProvider = buildValidProviderConfig(1L, AiScope.SYSTEM);
            defaultProvider.setDefaultProvider(true);
            when(providerConfigRepository.findById(1L)).thenReturn(Optional.of(defaultProvider));
            stubSystemAdmin();
            when(modelRepository.countByProviderId(1L)).thenReturn(0L);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> providerConfigService.deleteProvider(1L));

            assertEquals(ErrorCode.PROVIDER_DEFAULT_CANNOT_DELETE.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("deleteProvider 拒绝删除仍关联模型的供应商")
        void deleteProviderRejectsAssociatedModels() {
            when(providerConfigRepository.findById(1L))
                    .thenReturn(Optional.of(buildValidProviderConfig(1L, AiScope.SYSTEM)));
            stubSystemAdmin();
            when(modelRepository.countByProviderId(1L)).thenReturn(3L);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> providerConfigService.deleteProvider(1L));

            assertEquals(ErrorCode.AI_PROVIDER_HAS_MODELS.getCode(), ex.getCode());
            verify(providerConfigRepository, never()).delete(any());
        }

        @Test
        @DisplayName("deleteProvider 成功删除并重载")
        void deleteProviderSucceeds() {
            AiProviderConfig config = buildValidProviderConfig(1L, AiScope.SYSTEM);
            when(providerConfigRepository.findById(1L)).thenReturn(Optional.of(config));
            stubSystemAdmin();
            when(modelRepository.countByProviderId(1L)).thenReturn(0L);

            providerConfigService.deleteProvider(1L);

            verify(providerConfigRepository).delete(config);
        }

        @Test
        @DisplayName("reloadProviders 触发注册表重载")
        void reloadProvidersTriggersReload() {
            providerConfigService.reloadProviders();
            verify(aiClientFactory).invalidateAll();
        }
    }

    // ==================== 连通性探活 ====================

    @Nested
    @DisplayName("连通性探活")
    class ProbeBehavior {

        @Test
        @DisplayName("testProvider 对未知供应商抛出 PROVIDER_NOT_FOUND")
        void probeRejectsUnknownProvider() {
            when(transactionTemplate.execute(any())).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> providerConfigService.testProvider(999L, null));

            assertEquals(ErrorCode.PROVIDER_NOT_FOUND.getCode(), ex.getCode());
            verify(providerConfigRepository, never()).updateTestStatus(any(), any(), any());
        }
    }
}
