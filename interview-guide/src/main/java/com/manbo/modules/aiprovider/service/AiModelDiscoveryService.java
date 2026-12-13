package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiProtocol;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.model.ProviderTestResult;
import com.manbo.infrastructure.ai.protocol.ModelBuildContext;
import com.manbo.infrastructure.crypto.AesGcmCryptoService;
import com.manbo.modules.aiprovider.dto.ProviderPresetDTO;
import com.manbo.modules.aiprovider.dto.RemoteModelDiscoveryDTO;
import com.manbo.modules.aiprovider.dto.RemoteModelDiscoveryDTO.DiscoveredModelItem;
import com.manbo.modules.aiprovider.model.AiModel;
import com.manbo.modules.aiprovider.model.AiProviderConfig;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 供应商模型列表自动发现服务（事务外发 HTTP，复用按 scope 隔离的 SSRF 防护连接池）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiModelDiscoveryService {

    private static final int DISCOVERY_TIMEOUT_MS = 12_000;
    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    private static final String DEFAULT_ANTHROPIC_VERSION = "2023-06-01";

    private final AiProviderConfigRepository providerConfigRepository;
    private final AiModelRepository modelRepository;
    private final AesGcmCryptoService cryptoService;
    private final AiConfigValidator validator;
    private final CurrentUserContext currentUserContext;
    private final ProviderPresetRegistry presetRegistry;
    private final ModelBuildContext modelBuildContext;
    private final TransactionTemplate transactionTemplate;
    private final JsonMapper jsonMapper;
    private final ModelMetadataCatalog metadataCatalog;

    public RemoteModelDiscoveryDTO discoverModels(Long providerId) {
        DiscoveryContext ctx = transactionTemplate.execute(status -> loadDiscoveryContext(providerId));
        if (ctx == null) {
            throw new BusinessException(ErrorCode.PROVIDER_NOT_FOUND, "供应商不存在: " + providerId);
        }

        // WebSocket 实时语音协议无 HTTP /models 端点，直接返回官方推荐模型清单
        if (isSpeechOnlyProvider(ctx.supportedProtocols())) {
            List<DiscoveredModelItem> presetItems = buildFromPreset(ctx);
            return RemoteModelDiscoveryDTO.builder()
                    .providerId(providerId)
                    .source("PRESET")
                    .notice("实时语音供应商采用 WebSocket 协议，已为您加载官方推荐模型清单。")
                    .models(presetItems)
                    .build();
        }

        // 网络请求前再做一次 SSRF 与合法性校验
        validator.validateBaseUrl(ctx.baseUrl(), ctx.scope(), ctx.supportedProtocols());

        try {
            List<RawRemoteModel> remoteModels = fetchRemoteModels(ctx);
            List<DiscoveredModelItem> items = convertRemoteModels(ctx, remoteModels);
            return RemoteModelDiscoveryDTO.builder()
                    .providerId(providerId)
                    .source("REMOTE")
                    .notice(items.isEmpty() ? "上游接口返回了空模型列表，您可以尝试手动添加。" : null)
                    .models(items)
                    .build();
        } catch (Exception e) {
            log.warn("拉取供应商远程模型列表失败: providerId={}, baseUrl={}, error={}",
                    providerId, ctx.baseUrl(), e.getMessage());
            List<DiscoveredModelItem> fallback = buildFromPreset(ctx);
            String reason = summarizeError(e);
            return RemoteModelDiscoveryDTO.builder()
                    .providerId(providerId)
                    .source(fallback.isEmpty() ? "FAILED" : "FALLBACK_PRESET")
                    .notice(fallback.isEmpty()
                            ? "无法从上游获取模型列表（" + reason + "），请检查 API Key/地址或改用「手动添加」。"
                            : "无法实时拉取模型列表（" + reason + "），已回退展示常用推荐模型，也可手动添加。")
                    .models(fallback)
                    .build();
        }
    }

    /**
     * 零模型状态下的连通性初检：通过拉取上游模型列表接口验证 API Key 与网络连通性。
     */
    public ProviderTestResult probeViaModelList(Long providerId) {
        DiscoveryContext ctx = transactionTemplate.execute(status -> loadDiscoveryContext(providerId));
        if (ctx == null) {
            throw new BusinessException(ErrorCode.PROVIDER_NOT_FOUND, "供应商不存在: " + providerId);
        }
        if (isSpeechOnlyProvider(ctx.supportedProtocols())) {
            return ProviderTestResult.builder()
                    .success(false)
                    .message("实时语音供应商需先导入至少一个 ASR/TTS 模型后再执行 WebSocket 探活")
                    .build();
        }
        validator.validateBaseUrl(ctx.baseUrl(), ctx.scope(), ctx.supportedProtocols());
        try {
            List<RawRemoteModel> remoteModels = fetchRemoteModels(ctx);
            return ProviderTestResult.builder()
                    .success(true)
                    .message("连通性验证成功（已通过模型列表接口校验鉴权，发现 " + remoteModels.size() + " 个可用模型）")
                    .build();
        } catch (Exception e) {
            log.warn("零模型连通性初检失败: providerId={}, baseUrl={}, error={}",
                    providerId, ctx.baseUrl(), e.getMessage());
            return ProviderTestResult.builder()
                    .success(false)
                    .message("连通失败（" + summarizeError(e) + "），请检查 API Key 或 Base URL")
                    .build();
        }
    }

    private DiscoveryContext loadDiscoveryContext(Long providerId) {
        AiProviderConfig provider = providerConfigRepository.findById(providerId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROVIDER_NOT_FOUND, "供应商不存在: " + providerId));
        validator.validateReadable(provider.getScope(), provider.getOwnerUserId(),
                currentUserContext.currentUserId(), currentUserContext.isAdmin());

        Set<String> existingModelNames = modelRepository.findByProviderIdOrderByPriorityAscIdAsc(providerId).stream()
                .map(AiModel::getModelName)
                .filter(StringUtils::hasText)
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());

        String plainKey = StringUtils.hasText(provider.getApiKeyEncrypted())
                ? cryptoService.decrypt(provider.getApiKeyEncrypted())
                : null;

        String presetId = null;
        if (provider.getExtraConfig() != null && provider.getExtraConfig().get("presetId") instanceof String s) {
            presetId = s;
        }
        ProviderPresetDTO preset = presetRegistry.findById(presetId)
                .or(() -> presetRegistry.inferPreset(provider.getVendorType(), provider.getSupportedProtocols()))
                .orElse(null);

        return new DiscoveryContext(
                provider.getId(),
                provider.getScope(),
                provider.getBaseUrl(),
                plainKey,
                provider.getDefaultProtocol(),
                List.copyOf(provider.getSupportedProtocols()),
                provider.getExtraHeaders() != null ? Map.copyOf(provider.getExtraHeaders()) : Map.of(),
                existingModelNames,
                preset
        );
    }

    private List<RawRemoteModel> fetchRemoteModels(DiscoveryContext ctx) {
        if (isOllamaNative(ctx.supportedProtocols())) {
            String url = stripTrailingSlashes(ctx.baseUrl()) + "/api/tags";
            String body = executeGet(ctx, url, false, Map.of());
            return parseOllamaModels(body);
        }
        if (isAnthropicOnly(ctx.supportedProtocols())) {
            String base = stripTrailingSlashes(ctx.baseUrl());
            if (base.toLowerCase(Locale.ROOT).endsWith("/v1")) {
                base = base.substring(0, base.length() - 3);
            }
            String url = base + "/v1/models";
            Map<String, String> headers = new LinkedHashMap<>();
            if (StringUtils.hasText(ctx.plainApiKey())) {
                headers.put("x-api-key", ctx.plainApiKey().trim());
            }
            headers.put("anthropic-version", DEFAULT_ANTHROPIC_VERSION);
            String body = executeGet(ctx, url, false, headers);
            return parseOpenAiOrAnthropicModels(body);
        }
        String url = stripTrailingSlashes(ctx.baseUrl()) + "/models";
        String body = executeGet(ctx, url, true, Map.of());
        return parseOpenAiOrAnthropicModels(body);
    }

    private String executeGet(DiscoveryContext ctx, String url, boolean sendBearer, Map<String, String> defaultHeaders) {
        RestClient.Builder builder = modelBuildContext.restClientBuilder(ctx.scope(), DISCOVERY_TIMEOUT_MS);
        if (sendBearer && StringUtils.hasText(ctx.plainApiKey())) {
            builder.defaultHeader("Authorization", "Bearer " + ctx.plainApiKey().trim());
        }
        defaultHeaders.forEach((k, v) -> {
            if (StringUtils.hasText(k) && v != null) {
                builder.defaultHeader(k.trim(), v);
            }
        });
        ctx.extraHeaders().forEach((k, v) -> {
            if (StringUtils.hasText(k) && v != null) {
                builder.defaultHeader(k.trim(), v);
            }
        });

        String body = builder.build()
                .get()
                .uri(URI.create(url))
                .retrieve()
                .body(String.class);
        if (body == null) {
            return "";
        }
        if (body.length() > MAX_RESPONSE_BYTES) {
            throw new IllegalStateException("上游模型列表响应体超过限制");
        }
        return body;
    }

    private List<RawRemoteModel> parseOpenAiOrAnthropicModels(String rawJson) {
        if (!StringUtils.hasText(rawJson)) {
            return List.of();
        }
        JsonNode root = jsonMapper.readTree(rawJson);
        JsonNode dataNode = root.has("data") ? root.get("data") : root;
        if (dataNode == null || !dataNode.isArray()) {
            return List.of();
        }
        List<RawRemoteModel> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode item : dataNode) {
            String id = item.has("id") ? item.get("id").asString().trim() : "";
            if (!StringUtils.hasText(id) || !seen.add(id.toLowerCase(Locale.ROOT))) {
                continue;
            }
            String displayName = item.has("display_name") && !item.get("display_name").isNull()
                    ? item.get("display_name").asString().trim()
                    : id;
            result.add(new RawRemoteModel(id, StringUtils.hasText(displayName) ? displayName : id));
        }
        return result;
    }

    private List<RawRemoteModel> parseOllamaModels(String rawJson) {
        if (!StringUtils.hasText(rawJson)) {
            return List.of();
        }
        JsonNode root = jsonMapper.readTree(rawJson);
        JsonNode modelsNode = root.get("models");
        if (modelsNode == null || !modelsNode.isArray()) {
            return List.of();
        }
        List<RawRemoteModel> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode item : modelsNode) {
            String name = item.has("name") ? item.get("name").asString().trim() : "";
            if (!StringUtils.hasText(name) || !seen.add(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            result.add(new RawRemoteModel(name, name));
        }
        return result;
    }

    private List<DiscoveredModelItem> convertRemoteModels(DiscoveryContext ctx, List<RawRemoteModel> remoteModels) {
        Map<String, ProviderPresetDTO.PresetModelItem> presetLookup = new HashMap<>();
        if (ctx.preset() != null && ctx.preset().presetModels() != null) {
            for (ProviderPresetDTO.PresetModelItem pm : ctx.preset().presetModels()) {
                presetLookup.put(pm.modelName().toLowerCase(Locale.ROOT), pm);
            }
        }

        List<DiscoveredModelItem> items = new ArrayList<>(remoteModels.size());
        for (RawRemoteModel raw : remoteModels) {
            ProviderPresetDTO.PresetModelItem presetItem = presetLookup.get(raw.id().toLowerCase(Locale.ROOT));
            ModelMetadataCatalog.ResolvedMetadata meta = metadataCatalog.match(raw.id()).orElse(null);
            AiModelType type = presetItem != null
                    ? presetItem.modelType()
                    : (meta != null ? meta.modelType() : inferModelType(raw.id()));
            String protocol = presetItem != null && StringUtils.hasText(presetItem.apiProtocol())
                    ? presetItem.apiProtocol()
                    : resolveProtocolForType(ctx.supportedProtocols(), type, ctx.defaultProtocol());
            String displayName = presetItem != null && StringUtils.hasText(presetItem.displayName())
                    ? presetItem.displayName()
                    : (meta != null && StringUtils.hasText(meta.displayName()) && raw.displayName().equals(raw.id())
                    ? meta.displayName()
                    : raw.displayName());
            String group = meta != null && StringUtils.hasText(meta.group())
                    ? meta.group()
                    : inferGroup(raw.id(), type);
            Integer contextWindow = presetItem != null && presetItem.contextWindow() != null
                    ? presetItem.contextWindow()
                    : (meta != null ? meta.contextWindow() : null);
            Integer maxOutputTokens = presetItem != null && presetItem.maxOutputTokens() != null
                    ? presetItem.maxOutputTokens()
                    : (meta != null ? meta.maxOutputTokens() : null);
            Map<String, Object> capabilities = meta != null && meta.capabilities() != null
                    ? meta.capabilities()
                    : Map.of();
            boolean recommended = presetItem != null || (meta != null && meta.recommended());
            String disabledReason = resolveDisabledReason(ctx, type, protocol);
            boolean alreadyAdded = ctx.existingModelNames().contains(raw.id().toLowerCase(Locale.ROOT));

            items.add(DiscoveredModelItem.builder()
                    .modelName(raw.id())
                    .displayName(displayName)
                    .group(group)
                    .modelType(type)
                    .apiProtocol(protocol)
                    .contextWindow(contextWindow)
                    .maxOutputTokens(maxOutputTokens)
                    .capabilities(capabilities)
                    .defaultParams(presetItem != null && presetItem.defaultParams() != null ? presetItem.defaultParams() : Map.of())
                    .recommended(recommended)
                    .alreadyAdded(alreadyAdded)
                    .selectable(disabledReason == null)
                    .disabledReason(disabledReason)
                    .build());
        }

        // 排序优先级：可选 → 未导入 → 常用推荐置顶 → 能力类型 → 名称
        items.sort(Comparator
                .comparing(DiscoveredModelItem::selectable, Comparator.reverseOrder())
                .thenComparing(DiscoveredModelItem::alreadyAdded)
                .thenComparing(DiscoveredModelItem::recommended, Comparator.reverseOrder())
                .thenComparing(item -> item.modelType().ordinal())
                .thenComparing(DiscoveredModelItem::modelName, String.CASE_INSENSITIVE_ORDER));
        return items;
    }

    private List<DiscoveredModelItem> buildFromPreset(DiscoveryContext ctx) {
        if (ctx.preset() == null || ctx.preset().presetModels() == null) {
            return List.of();
        }
        List<DiscoveredModelItem> items = new ArrayList<>();
        for (ProviderPresetDTO.PresetModelItem pm : ctx.preset().presetModels()) {
            ModelMetadataCatalog.ResolvedMetadata meta = metadataCatalog.match(pm.modelName()).orElse(null);
            String protocol = StringUtils.hasText(pm.apiProtocol())
                    ? pm.apiProtocol()
                    : resolveProtocolForType(ctx.supportedProtocols(), pm.modelType(), ctx.defaultProtocol());
            String disabledReason = resolveDisabledReason(ctx, pm.modelType(), protocol);
            boolean alreadyAdded = ctx.existingModelNames().contains(pm.modelName().toLowerCase(Locale.ROOT));
            items.add(DiscoveredModelItem.builder()
                    .modelName(pm.modelName())
                    .displayName(pm.displayName())
                    .group(meta != null && StringUtils.hasText(meta.group()) ? meta.group() : inferGroup(pm.modelName(), pm.modelType()))
                    .modelType(pm.modelType())
                    .apiProtocol(protocol)
                    .contextWindow(pm.contextWindow() != null ? pm.contextWindow() : (meta != null ? meta.contextWindow() : null))
                    .maxOutputTokens(pm.maxOutputTokens() != null ? pm.maxOutputTokens() : (meta != null ? meta.maxOutputTokens() : null))
                    .capabilities(meta != null && meta.capabilities() != null ? meta.capabilities() : Map.of())
                    .defaultParams(pm.defaultParams() != null ? pm.defaultParams() : Map.of())
                    .recommended(true)
                    .alreadyAdded(alreadyAdded)
                    .selectable(disabledReason == null)
                    .disabledReason(disabledReason)
                    .build());
        }
        return items;
    }

    private String resolveDisabledReason(DiscoveryContext ctx, AiModelType type, String matchedProtocol) {
        if (type == AiModelType.EMBEDDING && ctx.scope() != AiScope.SYSTEM) {
            return "向量模型仅管理员可在系统作用域维护";
        }
        if (matchedProtocol == null) {
            return "当前供应商未启用支持 " + type.name() + " 的协议";
        }
        return null;
    }

    private String resolveProtocolForType(List<String> supported, AiModelType type, String defaultProtocol) {
        return switch (type) {
            case CHAT -> firstSupported(supported,
                    defaultProtocol,
                    AiProtocol.OPENAI_CHAT_COMPLETIONS.name(),
                    AiProtocol.ANTHROPIC_MESSAGES.name(),
                    AiProtocol.OLLAMA_CHAT.name(),
                    AiProtocol.OPENAI_RESPONSES.name());
            case EMBEDDING -> firstSupported(supported,
                    AiProtocol.OPENAI_EMBEDDINGS.name(),
                    AiProtocol.OLLAMA_EMBED.name());
            case ASR -> firstSupported(supported, AiProtocol.ALIYUN_ASR_REALTIME.name());
            case TTS -> firstSupported(supported, AiProtocol.ALIYUN_TTS_REALTIME.name());
            case RERANK, IMAGE -> null;
        };
    }

    private String firstSupported(List<String> supported, String... candidates) {
        for (String c : candidates) {
            if (c != null && supported.contains(c)) {
                return c;
            }
        }
        return null;
    }

    private AiModelType inferModelType(String modelId) {
        String lower = modelId.toLowerCase(Locale.ROOT);
        if (lower.contains("embed") || lower.startsWith("bge-") || lower.startsWith("m3e-")
                || lower.contains("gte-") || lower.contains("nomic-embed")) {
            return AiModelType.EMBEDDING;
        }
        if (lower.contains("rerank")) {
            return AiModelType.RERANK;
        }
        if (lower.contains("whisper") || lower.contains("paraformer") || lower.contains("-asr") || lower.startsWith("asr-")) {
            return AiModelType.ASR;
        }
        if (lower.contains("-tts") || lower.startsWith("tts-") || lower.contains("cosyvoice") || lower.contains("sambert")) {
            return AiModelType.TTS;
        }
        if (lower.contains("dall-e") || lower.contains("flux") || lower.contains("wanx")
                || lower.contains("imagen") || lower.contains("sdxl") || lower.contains("gpt-image")) {
            return AiModelType.IMAGE;
        }
        return AiModelType.CHAT;
    }

    private String inferGroup(String modelId, AiModelType type) {
        if (type == AiModelType.EMBEDDING) return "Embedding 向量";
        if (type == AiModelType.ASR || type == AiModelType.TTS) return "语音能力";
        if (type == AiModelType.IMAGE) return "图像生成";
        if (type == AiModelType.RERANK) return "重排序";
        String lower = modelId.toLowerCase(Locale.ROOT);
        if (lower.startsWith("deepseek")) return "DeepSeek";
        if (lower.startsWith("qwen") || lower.startsWith("qwq")) return "Qwen 通义千问";
        if (lower.startsWith("claude")) return "Claude";
        if (lower.startsWith("gpt-") || lower.startsWith("o1") || lower.startsWith("o3") || lower.startsWith("o4"))
            return "OpenAI";
        if (lower.startsWith("gemini")) return "Gemini";
        if (lower.startsWith("llama")) return "Llama";
        int slash = modelId.indexOf('/');
        if (slash > 0) {
            return modelId.substring(0, slash);
        }
        return "其他对话模型";
    }

    private boolean isSpeechOnlyProvider(List<String> protocols) {
        return !protocols.isEmpty() && protocols.stream().allMatch(p ->
                AiProtocol.ALIYUN_ASR_REALTIME.name().equals(p) || AiProtocol.ALIYUN_TTS_REALTIME.name().equals(p));
    }

    private boolean isOllamaNative(List<String> protocols) {
        return protocols.contains(AiProtocol.OLLAMA_CHAT.name()) || protocols.contains(AiProtocol.OLLAMA_EMBED.name());
    }

    private boolean isAnthropicOnly(List<String> protocols) {
        return protocols.size() == 1 && AiProtocol.ANTHROPIC_MESSAGES.name().equals(protocols.getFirst());
    }

    private String stripTrailingSlashes(String url) {
        String s = url.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private String summarizeError(Exception e) {
        if (e instanceof RestClientResponseException rre) {
            return "HTTP " + rre.getStatusCode().value();
        }
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }

    private record RawRemoteModel(String id, String displayName) {
    }

    private record DiscoveryContext(
            Long providerId,
            AiScope scope,
            String baseUrl,
            String plainApiKey,
            String defaultProtocol,
            List<String> supportedProtocols,
            Map<String, String> extraHeaders,
            Set<String> existingModelNames,
            ProviderPresetDTO preset
    ) {
    }
}
