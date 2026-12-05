package com.manbo.modules.aiprovider.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("AiProviderController 测试")
class AiProviderControllerTest {
//
//    @Mock
//    private AiProviderConfigService configService;
//    @InjectMocks
//    private AiProviderController controller;
//
//    @Test
//    @DisplayName("listProviders 返回 provider 列表")
//    void listProvidersReturnsProviderList() {
//        Map<String, AiProviderConfig.ProtocolEndpointConfig> configs = new LinkedHashMap<>();
//
//        configs.put("OPENAI_CHAT_COMPLETIONS", AiProviderConfig.ProtocolEndpointConfig.builder()
//                .endpointPath("https://api.openai.com/v1/chat/completions")
//                .headers(Map.of(
//                        "Authorization", "Bearer sk-xxxx",
//                        "Content-Type", "application/json"
//                ))
//                .build());
//
//        ProviderConfigDTO dto = ProviderConfigDTO.builder()
//                .id(1L)
//                .scope(AiScope.SYSTEM)
//                .ownerUserId(1L)
//                .providerCode("aliyun")
//                .displayName("阿里云")
//                .vendorType(AiVendorType.ALIYUN_BAILIAN)
//                .baseUrl("https://workspaceId.region.maas.aliyuncs.com")
//                .apiKeyMask("sk-a***b94")
//                .hasApiKey(true)
//                .defaultProtocol("OPENAI_CHAT_COMPLETIONS")
//                .supportedProtocols(List.of("OPENAI_CHAT_COMPLETIONS"))
//                .protocolConfigs(configs)
//                .enabled(true)
//                .defaultProvider(true)
//                .priority(1)
//                .lastTestedAt(OffsetDateTime.now())
//                .lastTestStatus(ProviderTestStatus.SUCCESS)
//                .version(1L)
//                .createdAt(OffsetDateTime.now())
//                .updatedAt(OffsetDateTime.now())
//                .build();
//
//        when(configService.listVisibleProviders()).thenReturn(List.of(dto));
//
//        Result<List<ProviderDTO>> result = controller.listProviders();
//
//        assertEquals(200, result.getCode());
//        assertEquals(1, result.getData().size());
//        assertEquals("dashscope", result.getData().get(0).id());
//    }
//
//    @Test
//    @DisplayName("getDefaultProvider 返回全局默认 provider")
//    void getDefaultProviderReturnsDefaultProvider() {
//        when(configService.getDefaultProvider())
//                .thenReturn(new DefaultProviderDTO("glm"));
//
//        Result<DefaultProviderDTO> result = controller.getDefaultProvider();
//
//        assertEquals(200, result.getCode());
//        assertEquals("glm", result.getData().defaultProvider());
//    }
//
//    @Test
//    @DisplayName("deleteProvider 调用 service")
//    void deleteProviderCallsService() {
//        doNothing().when(configService).deleteProvider("lmstudio");
//
//        Result<Void> result = controller.deleteProvider("lmstudio");
//
//        assertEquals(200, result.getCode());
//        verify(configService).deleteProvider("lmstudio");
//    }
}
