package com.manbo.modules.aiprovider.service;

import com.manbo.infrastructure.ai.model.AiModelType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 静态模型元数据字典（参考 Cherry Studio / LobeChat model-bank）：
 * 为上游 /models 返回的裸模型 ID 补齐友好名称、上下文窗口、能力标签与推荐标记。
 */
@Slf4j
@Component
public class ModelMetadataCatalog {

    private static final String CATALOG_PATH = "ai/model-catalog.json";
    private static final Pattern DATED_SNAPSHOT_SUFFIX = Pattern.compile(".*-(20\\d{2}[-_]?\\d{2}[-_]?\\d{2}|\\d{4})$");

    private final Map<String, CatalogEntry> exactIndex;
    private final List<CatalogEntry> prefixEntries;

    public ModelMetadataCatalog(JsonMapper jsonMapper) {
        Map<String, CatalogEntry> exact = new HashMap<>();
        List<CatalogEntry> prefixes = new ArrayList<>();
        ClassPathResource resource = new ClassPathResource(CATALOG_PATH);
        if (resource.exists()) {
            try (InputStream is = resource.getInputStream()) {
                JsonNode root = jsonMapper.readTree(is);
                if (root != null && root.isArray()) {
                    for (JsonNode node : root) {
                        CatalogEntry entry = parseEntry(node);
                        if (entry != null) {
                            exact.put(entry.pattern(), entry);
                            prefixes.add(entry);
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("加载静态模型元数据字典 {} 失败，将仅使用规则推断: {}", CATALOG_PATH, e.getMessage());
            }
        }
        // 按 pattern 长度降序排列，保证 "gpt-4o-mini" 优先于 "gpt-4o" 命中
        prefixes.sort(Comparator.comparingInt((CatalogEntry e) -> e.pattern().length()).reversed());
        this.exactIndex = Collections.unmodifiableMap(exact);
        this.prefixEntries = Collections.unmodifiableList(prefixes);
        log.info("已加载静态模型元数据字典: {} 条", this.prefixEntries.size());
    }

    public Optional<ResolvedMetadata> match(String rawModelId) {
        if (!StringUtils.hasText(rawModelId)) {
            return Optional.empty();
        }
        String normalized = rawModelId.trim().toLowerCase(Locale.ROOT);
        // 兼容 OpenRouter / SiliconFlow 的 "org/model" 与 Ollama 的 "model:tag"
        String bareName = stripNamespaceAndTag(normalized);

        CatalogEntry exact = exactIndex.get(normalized);
        if (exact == null && !bareName.equals(normalized)) {
            exact = exactIndex.get(bareName);
        }
        if (exact != null) {
            return Optional.of(toResolved(exact, exact.recommended()));
        }

        for (CatalogEntry entry : prefixEntries) {
            if (matchesPrefix(normalized, entry.pattern()) || matchesPrefix(bareName, entry.pattern())) {
                // 带日期后缀的旧快照（如 gpt-4o-2024-05-13）保留元信息但不打推荐标记，避免污染「常用推荐」视图
                boolean isDatedSnapshot = DATED_SNAPSHOT_SUFFIX.matcher(bareName).matches();
                boolean recommended = entry.recommended() && !isDatedSnapshot;
                return Optional.of(toResolved(entry, recommended));
            }
        }
        return Optional.empty();
    }

    private boolean matchesPrefix(String candidate, String pattern) {
        if (!candidate.startsWith(pattern)) {
            return false;
        }
        if (candidate.length() == pattern.length()) {
            return true;
        }
        char next = candidate.charAt(pattern.length());
        return next == '-' || next == '_' || next == ':' || next == '.';
    }

    private String stripNamespaceAndTag(String lower) {
        String s = lower;
        int slash = s.lastIndexOf('/');
        if (slash >= 0 && slash < s.length() - 1) {
            s = s.substring(slash + 1);
        }
        int colon = s.indexOf(':');
        if (colon > 0) {
            s = s.substring(0, colon);
        }
        return s;
    }

    private CatalogEntry parseEntry(JsonNode node) {
        String pattern = textOrNull(node, "pattern");
        String modelTypeRaw = textOrNull(node, "modelType");
        if (pattern == null || modelTypeRaw == null) {
            return null;
        }
        AiModelType modelType;
        try {
            modelType = AiModelType.valueOf(modelTypeRaw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
        Map<String, Object> capabilities = new LinkedHashMap<>();
        JsonNode capNode = node.get("capabilities");
        if (capNode != null && capNode.isObject()) {
            for (String field : capNode.propertyNames()) {
                JsonNode v = capNode.get(field);
                if (v != null && v.isBoolean()) {
                    capabilities.put(field, v.asBoolean());
                } else if (v != null && v.isString()) {
                    capabilities.put(field, v.asString());
                }
            }
        }
        return new CatalogEntry(
                pattern.toLowerCase(Locale.ROOT),
                textOrNull(node, "displayName"),
                textOrNull(node, "group"),
                modelType,
                intOrNull(node, "contextWindow"),
                intOrNull(node, "maxOutputTokens"),
                node.has("recommended") && node.get("recommended").asBoolean(false),
                Collections.unmodifiableMap(capabilities)
        );
    }

    private ResolvedMetadata toResolved(CatalogEntry entry, boolean recommended) {
        return new ResolvedMetadata(
                entry.displayName(),
                entry.group(),
                entry.modelType(),
                entry.contextWindow(),
                entry.maxOutputTokens(),
                recommended,
                entry.capabilities()
        );
    }

    private String textOrNull(JsonNode node, String field) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        String s = v.asString().trim();
        return s.isEmpty() ? null : s;
    }

    private Integer intOrNull(JsonNode node, String field) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull() || !v.isNumber()) {
            return null;
        }
        return v.asInt();
    }

    private record CatalogEntry(
            String pattern,
            String displayName,
            String group,
            AiModelType modelType,
            Integer contextWindow,
            Integer maxOutputTokens,
            boolean recommended,
            Map<String, Object> capabilities
    ) {
    }

    public record ResolvedMetadata(
            String displayName,
            String group,
            AiModelType modelType,
            Integer contextWindow,
            Integer maxOutputTokens,
            boolean recommended,
            Map<String, Object> capabilities
    ) {
    }
}