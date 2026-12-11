package com.manbo.modules.knowledgebase.repository;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.Array;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 向量存储Repository
 * 负责向量数据的增删改查操作
 */
@Slf4j
@Repository
@RequiredArgsConstructor
public class VectorRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    /**
     * 删除指定知识库的所有向量数据
     * 使用 SQL 直接删除，利用数据库索引和删除能力
     * <p>
     * Spring AI PgVectorStore 默认表名为 vector_store，元数据存储在 metadata 字段（JSONB类型）
     *
     * @param knowledgeBaseId 知识库ID
     * @return 删除的行数
     */
    public int deleteByKnowledgeBaseId(Long knowledgeBaseId) {
        log.info("开始删除知识库向量数据: kbId={}", knowledgeBaseId);

        /*
         * 注意：
         * 1. metadata 字段是 json 类型，不支持 jsonb_exists 函数。
         * 2. 使用 metadata->>'key' IS NOT NULL 来替代键存在性检查，这在 json/jsonb 下都有效。
         * 3. 这种写法完全避开了 PostgreSQL 的 '?' 操作符，不会引起 JDBC 占位符冲突。
         */
        String sql = """
                DELETE FROM vector_store
                WHERE metadata->>'kb_id' = ?
                   OR (metadata->>'kb_id_long' IS NOT NULL AND (metadata->>'kb_id_long')::bigint = ?)
                """;

        try {
            // 第一个参数转为 String 匹配 kb_id，第二个参数保持 Long 匹配 kb_id_long
            int deletedRows = jdbcTemplate.update(sql, knowledgeBaseId.toString(), knowledgeBaseId);

            if (deletedRows > 0) {
                log.info("成功删除知识库向量数据: kbId={}, 删除行数={}", knowledgeBaseId, deletedRows);
            } else {
                log.info("未找到相关向量数据，无需删除: kbId={}", knowledgeBaseId);
            }

            return deletedRows;

        } catch (Exception e) {
            log.error("执行删除向量 SQL 失败: kbId={}, error={}", knowledgeBaseId, e.getMessage(), e);
            // 抛出异常以触发事务回滚
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_DELETE_FAILED, "删除向量数据失败");
        }
    }

    /**
     * 删除指定向量化任务写入的临时向量数据。
     */
    public int deleteByVectorJobId(String jobId) {
        String sql = """
                DELETE FROM vector_store
                WHERE metadata->>'kb_vector_job_id' = ?
                """;
        try {
            int deletedRows = jdbcTemplate.update(sql, jobId);
            log.info("已清理临时向量数据: jobId={}, 删除行数={}", jobId, deletedRows);
            return deletedRows;
        } catch (Exception e) {
            log.error("清理临时向量数据失败: jobId={}, error={}", jobId, e.getMessage(), e);
            throw new BusinessException(
                    ErrorCode.KNOWLEDGE_BASE_VECTORIZATION_FAILED, "清理临时向量数据失败");
        }
    }

    /**
     * 将临时向量任务提升为当前知识库的正式向量数据。
     */
    public int promoteVectorJob(Long knowledgeBaseId, String jobId) {
        String sql = """
                UPDATE vector_store
                SET metadata = jsonb_set(
                        metadata,
                        '{kb_id}',
                        to_jsonb(?::text),
                        true
                    ) - 'kb_vector_job_id' - 'kb_target_id'
                WHERE metadata->>'kb_vector_job_id' = ?
                """;
        try {
            int updatedRows = jdbcTemplate.update(sql, knowledgeBaseId.toString(), jobId);
            log.info("临时向量数据已提升为正式数据: kbId={}, jobId={}, 更新行数={}",
                    knowledgeBaseId, jobId, updatedRows);
            return updatedRows;
        } catch (Exception e) {
            log.error("提升临时向量数据失败: kbId={}, jobId={}, error={}",
                    knowledgeBaseId, jobId, e.getMessage(), e);
            throw new BusinessException(
                    ErrorCode.KNOWLEDGE_BASE_VECTORIZATION_FAILED, "提升临时向量数据失败");
        }
    }

    /**
     * P1-3: PostgreSQL 原生词法检索（仅在指定 kb_id 范围内），与向量检索组成混合检索。
     */
    public List<Document> keywordSearchByKnowledgeBases(String query, List<Long> knowledgeBaseIds, int limit) {
        if (query == null || query.isBlank() || knowledgeBaseIds == null || knowledgeBaseIds.isEmpty()) {
            return List.of();
        }
        String[] kbIdStrings = knowledgeBaseIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .map(String::valueOf)
                .toArray(String[]::new);
        if (kbIdStrings.length == 0) {
            return List.of();
        }

        String sql = """
                SELECT id::text AS id,
                       content,
                       metadata::text AS metadata_json,
                       word_similarity(?, content) AS lex_score
                FROM vector_store
                WHERE metadata->>'kb_id' = ANY(?)
                  AND (word_similarity(?, content) >= 0.15 OR content ILIKE ?)
                ORDER BY lex_score DESC
                LIMIT ?
                """;

        String likePattern = "%" + escapeLike(query.trim()) + "%";
        return jdbcTemplate.query(con -> {
            var ps = con.prepareStatement(sql);
            Array kbArray = con.createArrayOf("text", kbIdStrings);
            ps.setString(1, query.trim());
            ps.setArray(2, kbArray);
            ps.setString(3, query.trim());
            ps.setString(4, likePattern);
            ps.setInt(5, Math.max(limit, 1));
            return ps;
        }, (rs, rowNum) -> {
            String id = rs.getString("id");
            String content = rs.getString("content");
            double lexScore = rs.getDouble("lex_score");
            Map<String, Object> metadata = parseMetadata(rs.getString("metadata_json"));
            metadata.put("lex_score", lexScore);
            return Document.builder()
                    .id(id)
                    .text(content != null ? content : "")
                    .metadata(metadata)
                    .score(lexScore)
                    .build();
        });
    }

    private String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private Map<String, Object> parseMetadata(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }
}
