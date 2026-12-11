package com.manbo.modules.knowledgebase.service;

import com.manbo.modules.knowledgebase.config.KnowledgeBaseQueryProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 基于标准 HTTP /rerank 协议的精排实现（兼容 SiliconFlow / Jina / Cohere / 自部署 vLLM / TEI）。
 * 任意网络异常、超时或解析异常均静默降级为原候选顺序，不影响主链路可用性。
 */
@Slf4j
@Component
public class HttpRagReranker implements RagReranker {

    private final KnowledgeBaseQueryProperties.Rerank config;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public HttpRagReranker(KnowledgeBaseQueryProperties properties, ObjectMapper objectMapper) {
        this.config = properties.getRerank();
        this.objectMapper = objectMapper;
        int timeout = (int) Math.max(config.getTimeoutMs(), 500L);
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(Math.min(timeout, 1500)));
        factory.setReadTimeout(Duration.ofMillis(timeout));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public List<Document> rerank(String query, List<Document> candidates, int fallbackTopK) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        int limit = Math.max(1, fallbackTopK);
        if (!config.isEnabled() || !StringUtils.hasText(config.getEndpoint()) || candidates.size() <= 1) {
            return candidates.stream().limit(limit).toList();
        }

        int topN = Math.clamp(config.getTopN(), 1, candidates.size());
        long start = System.nanoTime();
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", config.getModel());
            body.put("query", query);
            body.put("documents", candidates.stream().map(d -> d.getText() == null ? "" : d.getText()).toList());
            body.put("top_n", topN);

            RestClient.RequestBodySpec spec = restClient.post()
                    .uri(config.getEndpoint().trim())
                    .contentType(MediaType.APPLICATION_JSON);
            if (StringUtils.hasText(config.getApiKey())) {
                spec = spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + config.getApiKey().trim());
            }

            String raw = spec.body(body).retrieve().body(String.class);
            if (!StringUtils.hasText(raw)) {
                return candidates.stream().limit(limit).toList();
            }

            JsonNode root = objectMapper.readTree(raw);
            JsonNode results = root.has("results") ? root.get("results") : root.path("output").path("results");
            if (!results.isArray() || results.isEmpty()) {
                return candidates.stream().limit(limit).toList();
            }

            List<Document> reranked = new ArrayList<>(topN);
            for (JsonNode item : results) {
                int idx = item.path("index").asInt(-1);
                double score = item.path("relevance_score").asDouble(
                        item.path("score").asDouble(-1.0));
                if (idx < 0 || idx >= candidates.size()) {
                    continue;
                }
                if (score >= 0 && config.getMinScore() > 0 && score < config.getMinScore()) {
                    continue;
                }
                Document origin = candidates.get(idx);
                Map<String, Object> meta = new LinkedHashMap<>(origin.getMetadata());
                meta.put("rerank_score", score);
                reranked.add(Document.builder()
                        .id(origin.getId())
                        .text(origin.getText())
                        .metadata(meta)
                        .score(score >= 0 ? score : origin.getScore())
                        .build());
            }

            long costMs = (System.nanoTime() - start) / 1_000_000;
            log.info("RAG Rerank 完成: candidates={}, kept={}, costMs={}", candidates.size(), reranked.size(), costMs);
            return reranked;
        } catch (Exception e) {
            log.warn("RAG Rerank 失败，降级使用 RRF 原排序: {}", e.getMessage());
            return candidates.stream().limit(limit).toList();
        }
    }
}
