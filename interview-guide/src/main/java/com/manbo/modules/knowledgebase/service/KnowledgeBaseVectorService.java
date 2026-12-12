package com.manbo.modules.knowledgebase.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.common.transaction.TransactionalExecutor;
import com.manbo.infrastructure.ai.runtime.AiConfigResolver;
import com.manbo.infrastructure.ai.runtime.AiRouteRequest;
import com.manbo.infrastructure.ai.runtime.EmbeddingModelScope;
import com.manbo.modules.knowledgebase.config.KnowledgeBaseVectorProperties;
import com.manbo.modules.knowledgebase.model.KnowledgeBase;
import com.manbo.modules.knowledgebase.repository.KnowledgeBaseRepository;
import com.manbo.modules.knowledgebase.repository.VectorRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TextSplitter;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.DigestUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/**
 * 知识库向量存储服务
 * 负责文档分块、向量化和检索
 */
@Slf4j
@Service
public class KnowledgeBaseVectorService {

    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    /**
     * 阿里云 DashScope Embedding API 批量大小限制
     */
    private static final int MAX_BATCH_SIZE = 10;
    private static final int RRF_K = 60;
    private static final ExecutorService HYBRID_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();
    private static final String TEMP_KB_ID_PREFIX = "pending:";
    private static final String METADATA_KB_ID = "kb_id";
    private static final String METADATA_TARGET_KB_ID = "kb_target_id";
    private static final String METADATA_VECTOR_JOB_ID = "kb_vector_job_id";
    private static final String METADATA_CHUNK_STRATEGY = "chunk_strategy";

    private final VectorStore vectorStore;
    private final TextSplitter textSplitter;
    private final VectorRepository vectorRepository;
    private final TransactionalExecutor transactionalExecutor;
    private final KnowledgeBaseVectorProperties vectorProperties;
    private final KnowledgeBasePersistenceService persistenceService;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final AiConfigResolver aiConfigResolver;
    private final RagReranker ragReranker;

    @Autowired
    public KnowledgeBaseVectorService(
            VectorStore vectorStore,
            VectorRepository vectorRepository,
            TransactionalExecutor transactionalExecutor,
            KnowledgeBaseVectorProperties vectorProperties,
            KnowledgeBasePersistenceService persistenceService,
            KnowledgeBaseRepository knowledgeBaseRepository,
            AiConfigResolver aiConfigResolver,
            ObjectProvider<RagReranker> ragRerankerProvider
    ) {
        this.vectorStore = vectorStore;
        this.vectorRepository = vectorRepository;
        this.transactionalExecutor = transactionalExecutor;
        this.vectorProperties = vectorProperties;
        this.persistenceService = persistenceService;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.aiConfigResolver = aiConfigResolver;
        this.ragReranker = ragRerankerProvider != null ? ragRerankerProvider.getIfAvailable() : null;
        // Chunk 策略由 app.ai.rag.vectorization 配置驱动（仅 Spring AI 原生参数，无 overlap）
        this.textSplitter = vectorProperties.createTextSplitter();
    }

    KnowledgeBaseVectorService(
            VectorStore vectorStore,
            VectorRepository vectorRepository,
            TransactionalExecutor transactionalExecutor,
            KnowledgeBaseVectorProperties vectorProperties,
            KnowledgeBasePersistenceService persistenceService
    ) {
        this(vectorStore, vectorRepository, transactionalExecutor, vectorProperties,
                persistenceService, null, null, null);
    }

    KnowledgeBaseVectorService(VectorStore vectorStore, VectorRepository vectorRepository) {
        this(vectorStore, vectorRepository, null, new KnowledgeBaseVectorProperties(),
                null, null, null, null);
    }

    /**
     * 将知识库内容向量化并存储
     *
     * @param knowledgeBaseId 知识库ID
     * @param content         知识库文本内容
     */
    public void vectorizeAndStore(Long knowledgeBaseId, String content) {
        vectorizeAndStore(knowledgeBaseId, content, () -> {
        });
    }

    /**
     * 带进度心跳回调的向量化：分块完成与每个 Embedding 批次后回调（由调用方决定节流）。
     */
    public void vectorizeAndStore(Long knowledgeBaseId, String content, Runnable progressHeartbeat) {
        vectorizeAndStore(knowledgeBaseId, content, null, progressHeartbeat);
    }

    /**
     * 带执行代次的向量化。临时向量仅在数据库锁内确认当前代次仍有效后才会被提升。
     */
    public void vectorizeAndStore(Long knowledgeBaseId, String content, String attemptId,
                                  Runnable progressHeartbeat) {
        vectorizeAndStore(knowledgeBaseId, content, attemptId, progressHeartbeat,
                new SourceInfo("", "", null));
    }

    public void vectorizeAndStore(Long knowledgeBaseId, String content, String attemptId,
                                  Runnable progressHeartbeat, SourceInfo source) {
        String jobId = null;
        try {
            if (knowledgeBaseId == null) {
                throw new IllegalArgumentException("knowledgeBaseId不能为空");
            }
            jobId = UUID.randomUUID().toString();
            log.info("开始向量化知识库: kbId={}, jobId={}, contentLength={}",
                    knowledgeBaseId, jobId, content.length());

            // 1. 将文本分块
            String configJson = vectorConfigJson();
            String fileHash = source.fileHash() == null || source.fileHash().isBlank()
                    ? DigestUtils.md5DigestAsHex(content.getBytes(StandardCharsets.UTF_8)) : source.fileHash();
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("source_kb_id", knowledgeBaseId.toString());
            metadata.put("source_name", source.name() == null ? "" : source.name());
            metadata.put("source_filename", source.filename() == null ? "" : source.filename());
            metadata.put("chunk_strategy", vectorProperties.getStrategyVersion());
            List<Document> chunks = textSplitter.apply(List.of(new Document(content, metadata)));
            for (int i = 0; i < chunks.size(); i++) {
                Document chunk = chunks.get(i);
                chunk.getMetadata().put("chunk_index", i);
                chunk.getMetadata().put("total_chunks", chunks.size());
                // 仅 metadata 稳定；保留随机 Document ID，避免 pending upsert 覆盖旧正式向量。
                chunk.getMetadata().put("source_id", DigestUtils.md5DigestAsHex(
                        (fileHash + "\n" + configJson + "\n" + i).getBytes(StandardCharsets.UTF_8)));
            }

            log.info("文本分块完成: {} 个chunks", chunks.size());

            // 2. 为每个 chunk 添加临时 metadata，成功后再提升为正式 kb_id。
            applyPendingMetadata(chunks, knowledgeBaseId, jobId);

            // 分块完成心跳
            progressHeartbeat.run();

            // 3. 锁定本次向量化使用的 SYSTEM 默认 Embedding 模型 ID，避免分批中途切默认导致向量空间分裂
            int totalChunks = chunks.size();
            Long embeddingModelId = resolveEmbeddingModelIdForVectorization(totalChunks);

            // 4. 在 ScopedValue 作用域内分批向量化并存储（阿里云 DashScope API 限制 batch size <= 10）
            int batchCount = (totalChunks + MAX_BATCH_SIZE - 1) / MAX_BATCH_SIZE; // 向上取整
            log.info("开始分批向量化: 总共 {} 个chunks，分 {} 批处理，每批最多 {} 个，embeddingModelId={}",
                    totalChunks, batchCount, MAX_BATCH_SIZE, embeddingModelId);
            EmbeddingModelScope.runWithModelId(embeddingModelId, () -> {
                for (int i = 0; i < batchCount; i++) {
                    int start = i * MAX_BATCH_SIZE;
                    int end = Math.min(start + MAX_BATCH_SIZE, totalChunks);
                    List<Document> batch = chunks.subList(start, end);
                    log.debug("处理第 {}/{} 批: chunks {}-{}", i + 1, batchCount, start + 1, end);
                    vectorStore.add(batch);
                    // Embedding 批次心跳（调用方节流）
                    progressHeartbeat.run();
                }
            });

            // 5. 提升向量并同步固化 knowledge_bases.embedding_model_id
            if (attemptId != null && persistenceService != null) {
                if (embeddingModelId != null) {
                    persistenceService.activateVectorJobAndUpdateSnapshot(
                            knowledgeBaseId, attemptId, jobId, totalChunks, configJson, embeddingModelId);
                } else {
                    persistenceService.activateVectorJobAndUpdateSnapshot(
                            knowledgeBaseId, attemptId, jobId, totalChunks, configJson);
                }
            } else {
                activateVectorJob(knowledgeBaseId, jobId);
                // 兼容直接调用：提升成功后再以独立短事务写入快照
                updateVectorizationSnapshot(knowledgeBaseId, totalChunks, configJson, embeddingModelId);
            }
            log.info("知识库向量化完成: kbId={}, jobId={}, chunks={}, batches={}, embeddingModelId={}",
                    knowledgeBaseId, jobId, totalChunks, batchCount, embeddingModelId);
        } catch (Exception e) {
            cleanupPendingVectorJob(knowledgeBaseId, jobId);
            log.error("向量化知识库失败: kbId={}, jobId={}", knowledgeBaseId, jobId, e);
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_VECTORIZATION_FAILED,
                    "向量化知识库失败: " + e.getMessage(), e);
        }
    }

    private Long resolveEmbeddingModelIdForVectorization(int totalChunks) {
        if (totalChunks <= 0 || aiConfigResolver == null) {
            return null;
        }
        return aiConfigResolver.resolve(AiRouteRequest.embedding(null)).modelId();
    }

    private void applyPendingMetadata(List<Document> chunks, Long knowledgeBaseId, String jobId) {
        String pendingKbId = TEMP_KB_ID_PREFIX + knowledgeBaseId + ":" + jobId;
        chunks.forEach(chunk -> {
            chunk.getMetadata().put(METADATA_KB_ID, pendingKbId);
            chunk.getMetadata().put(METADATA_TARGET_KB_ID, knowledgeBaseId.toString());
            chunk.getMetadata().put(METADATA_VECTOR_JOB_ID, jobId);
            // 在 add 前写入策略标识：promote 只改 kb_id，不会回填
            chunk.getMetadata().put(METADATA_CHUNK_STRATEGY, vectorProperties.getStrategyVersion());
        });
    }

    /**
     * 基于多个知识库进行相似度搜索。
     *
     * <p>检索前先校验所选知识库固化的 {@code embedding_model_id} 是否一致：
     * <ul>
     *   <li>全部一致 → 通过 {@link EmbeddingModelScope} 透传该 modelId，走第 1 级显式路由；</li>
     *   <li>跨多个不同向量模型 → 直接抛业务异常拦截，防止不同向量空间混查；</li>
     *   <li>全为历史未绑定记录 → 兼容走第 4 级 SYSTEM 默认 Embedding 模型。</li>
     * </ul>
     *
     * @param query            查询文本
     * @param knowledgeBaseIds 知识库ID列表（如果为空则搜索所有）
     * @param topK             返回top K个结果
     * @return 相关文档列表
     */
    public List<Document> similaritySearch(String query, List<Long> knowledgeBaseIds, int topK, double minScore) {
        Long targetEmbeddingModelId = resolveSearchEmbeddingModelId(knowledgeBaseIds);
        return executeHybridSearch(query, knowledgeBaseIds, targetEmbeddingModelId, topK, minScore);
    }

    /**
     * P1-6 免重复查库入口：调用方已加载并校验归属的 KnowledgeBase 列表。
     */
    public List<Document> similaritySearchWithEntities(
            String query, List<KnowledgeBase> knowledgeBases, int topK, double minScore) {
        List<Long> kbIds = knowledgeBases.stream().map(KnowledgeBase::getId).toList();
        Long targetEmbeddingModelId = validateAndResolveEmbeddingModelId(knowledgeBases);
        return executeHybridSearch(query, kbIds, targetEmbeddingModelId, topK, minScore);
    }

    private List<Document> executeHybridSearch(
            String query, List<Long> knowledgeBaseIds, Long targetEmbeddingModelId, int topK, double minScore) {
        log.info("混合检索开始: queryLength={}, kbIds={}, topK={}, minScore={}",
                query.length(), knowledgeBaseIds, topK, minScore);

        int recallK = Math.max(topK * 2, 16);

        // 1. 并发启动词法检索（不依赖 Embedding API，延迟通常 < 20ms）
        CompletableFuture<List<Document>> lexicalFuture = (vectorRepository != null
                && knowledgeBaseIds != null && !knowledgeBaseIds.isEmpty())
                ? CompletableFuture.supplyAsync(() -> {
            try {
                return vectorRepository.keywordSearchByKnowledgeBases(query, knowledgeBaseIds, recallK);
            } catch (Exception e) {
                log.warn("词法检索降级跳过，仅使用向量检索: {}", e.getMessage());
                return List.of();
            }
        }, HYBRID_EXECUTOR)
                : CompletableFuture.completedFuture(List.of());

        // 2. 当前线程在 ScopedValue 作用域内执行向量检索（绝不再回退无 kb_id 过滤的全库扫描）
        List<Document> vectorDocs = EmbeddingModelScope.callWithModelId(targetEmbeddingModelId, () -> {
            SearchRequest.Builder builder = SearchRequest.builder()
                    .query(query)
                    .topK(recallK);
            if (minScore > 0) {
                builder.similarityThreshold(minScore);
            }
            if (knowledgeBaseIds != null && !knowledgeBaseIds.isEmpty()) {
                builder.filterExpression(buildKbFilterExpression(knowledgeBaseIds));
            }
            try {
                return vectorStore.similaritySearch(builder.build());
            } catch (BusinessException e) {
                throw e;
            } catch (Exception e) {
                log.error("向量检索失败: kbIds={}", knowledgeBaseIds, e);
                throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_QUERY_FAILED, "向量检索失败，请稍后重试", e);
            }
        });

        List<Document> lexicalDocs = lexicalFuture.join();
        // 启用精排时先取更多候选（>=15）交给 Reranker，否则直接按 topK 截断
        int rerankCandidates = ragReranker != null ? Math.max(topK, 15) : topK;
        List<Document> fused = fuseWithRrf(vectorDocs, lexicalDocs, rerankCandidates);
        List<Document> finalDocs = ragReranker != null
                ? ragReranker.rerank(query, fused, topK)
                : fused;
        log.info("混合检索完成: vectorHits={}, lexicalHits={}, fusedHits={}, finalHits={}, embeddingModelId={}",
                vectorDocs.size(), lexicalDocs.size(), fused.size(), finalDocs.size(), targetEmbeddingModelId);
        return finalDocs;
    }

    /**
     * RRF（Reciprocal Rank Fusion）融合排序：
     * 保留原向量相似度分数作为最终 Document.score（便于后续分数门控），排序按 RRF 分降序。
     */
    private List<Document> fuseWithRrf(List<Document> vectorDocs, List<Document> lexicalDocs, int topK) {
        if (lexicalDocs.isEmpty()) {
            return vectorDocs.stream().limit(topK).collect(Collectors.toList());
        }
        Map<String, Document> docById = new LinkedHashMap<>();
        Map<String, Double> rrfScore = new HashMap<>();

        for (int i = 0; i < vectorDocs.size(); i++) {
            Document d = vectorDocs.get(i);
            docById.put(d.getId(), d);
            rrfScore.merge(d.getId(), 1.0 / (RRF_K + i + 1), Double::sum);
        }
        for (int i = 0; i < lexicalDocs.size(); i++) {
            Document d = lexicalDocs.get(i);
            // 若该块仅由词法命中，给一个略高于兜底的权重，不覆盖已有向量分
            docById.putIfAbsent(d.getId(), d);
            rrfScore.merge(d.getId(), 0.8 / (RRF_K + i + 1), Double::sum);
        }

        return docById.values().stream()
                .sorted(Comparator.comparingDouble((Document d) -> rrfScore.getOrDefault(d.getId(), 0.0)).reversed())
                .limit(topK)
                .collect(Collectors.toList());
    }

    /**
     * P1-4 / P1-6 公共入口：校验一批已加载的知识库是否属于同一向量空间，返回应使用的 embeddingModelId（可为 null 表示历史默认）。
     */
    public Long validateAndResolveEmbeddingModelId(List<KnowledgeBase> kbs) {
        if (kbs == null || kbs.isEmpty()) {
            return null;
        }
        Set<Long> boundModelIds = new LinkedHashSet<>();
        boolean hasUnbound = false;
        for (KnowledgeBase kb : kbs) {
            if (kb.getEmbeddingModelId() != null) {
                boundModelIds.add(kb.getEmbeddingModelId());
            } else {
                hasUnbound = true;
            }
        }
        if (boundModelIds.size() > 1) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_QUERY_FAILED,
                    "所选知识库使用不同向量模型，请先统一重向量化后再联合检索");
        }
        if (boundModelIds.size() == 1) {
            Long boundModelId = boundModelIds.iterator().next();
            if (hasUnbound && aiConfigResolver != null) {
                Long systemDefaultId = aiConfigResolver.resolve(AiRouteRequest.embedding(null)).modelId();
                if (!Objects.equals(boundModelId, systemDefaultId)) {
                    throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_QUERY_FAILED,
                            "所选知识库中存在未绑定向量模型的历史知识库且与当前默认模型不一致，请先重向量化后再联合检索");
                }
            }
            return boundModelId;
        }
        return null;
    }

    /**
     * 解析并校验所选知识库应使用的 Embedding 模型 ID。
     */
    private Long resolveSearchEmbeddingModelId(List<Long> knowledgeBaseIds) {
        if (knowledgeBaseRepository == null || knowledgeBaseIds == null || knowledgeBaseIds.isEmpty()) {
            return null;
        }
        List<Long> distinctIds = knowledgeBaseIds.stream().filter(Objects::nonNull).distinct().toList();
        return distinctIds.isEmpty() ? null
                : validateAndResolveEmbeddingModelId(knowledgeBaseRepository.findAllById(distinctIds));
    }

    private String buildKbFilterExpression(List<Long> knowledgeBaseIds) {
        String values = knowledgeBaseIds.stream()
                .filter(Objects::nonNull)
                .map(String::valueOf)
                .map(id -> "'" + id + "'")
                .collect(Collectors.joining(", "));
        return "kb_id in [" + values + "]";
    }

    /**
     * 删除指定知识库的所有向量数据
     * 委托给 VectorRepository 处理
     *
     * @param knowledgeBaseId 知识库ID
     */
    public void deleteByKnowledgeBaseId(Long knowledgeBaseId) {
        try {
            deleteByKnowledgeBaseIdStrict(knowledgeBaseId);
        } catch (Exception e) {
            log.error("删除向量数据失败: kbId={}", knowledgeBaseId, e);
        }
    }

    private void deleteByKnowledgeBaseIdStrict(Long knowledgeBaseId) {
        runVectorRepositoryMutation(() -> vectorRepository.deleteByKnowledgeBaseId(knowledgeBaseId));
    }

    private void activateVectorJob(Long knowledgeBaseId, String jobId) {
        runVectorRepositoryMutation(() -> {
            vectorRepository.deleteByKnowledgeBaseId(knowledgeBaseId);
            vectorRepository.promoteVectorJob(knowledgeBaseId, jobId);
        });
    }

    /**
     * 向量化成功后的配置快照：chunkCount、vectorConfig（无密钥 JSON）、embeddingModelId、vectorizedAt。
     * 失败（含清理）路径不会调用；与 Embedding 写入不在同一事务。
     */
    private void updateVectorizationSnapshot(Long knowledgeBaseId, int chunkCount,
                                             String configJson, Long embeddingModelId) {
        if (persistenceService == null) {
            return;
        }
        Runnable update = embeddingModelId != null
                ? () -> persistenceService.updateVectorizationSnapshot(
                knowledgeBaseId, chunkCount, configJson, embeddingModelId)
                : () -> persistenceService.updateVectorizationSnapshot(
                knowledgeBaseId, chunkCount, configJson);
        if (transactionalExecutor == null) {
            update.run();
            return;
        }
        transactionalExecutor.run(update);
    }

    private String vectorConfigJson() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("splitter", vectorProperties.getSplitter());
        config.put("chunkSize", vectorProperties.getChunkSize());
        config.put("minChunkSizeChars", vectorProperties.getMinChunkSizeChars());
        config.put("minChunkLengthToEmbed", vectorProperties.getMinChunkLengthToEmbed());
        config.put("maxNumChunks", vectorProperties.getMaxNumChunks());
        config.put("keepSeparator", vectorProperties.isKeepSeparator());
        config.put("punctuationMarks", vectorProperties.getPunctuationMarks());
        config.put("strategyVersion", vectorProperties.getStrategyVersion());
        try {
            return JSON_MAPPER.writeValueAsString(config);
        } catch (JacksonException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "向量化配置快照序列化失败");
        }
    }

    private void cleanupPendingVectorJob(Long knowledgeBaseId, String jobId) {
        if (jobId == null) {
            return;
        }
        try {
            runVectorRepositoryMutation(() -> vectorRepository.deleteByVectorJobId(jobId));
        } catch (Exception cleanupError) {
            log.warn("清理临时向量数据失败，可后续按 jobId 补偿: kbId={}, jobId={}", knowledgeBaseId, jobId, cleanupError);
        }
    }

    private void runVectorRepositoryMutation(Runnable action) {
        if (transactionalExecutor == null) {
            action.run();
            return;
        }
        transactionalExecutor.run(action);
    }

    /**
     * 文件哈希只用于可复现标识，不用于鉴权；来源信息由已加载的业务实体提供。
     */
    public record SourceInfo(String name, String filename, String fileHash) {
    }
}
