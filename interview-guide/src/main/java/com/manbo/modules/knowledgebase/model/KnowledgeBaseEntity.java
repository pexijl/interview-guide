package com.manbo.modules.knowledgebase.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 知识库实体。
 */
@Getter
@Setter
@Entity
@Table(name = "knowledge_bases", indexes = {
        @Index(name = "idx_kb_hash", columnList = "fileHash", unique = true),
        @Index(name = "idx_kb_category", columnList = "category")
        // 建议补充：@Index(name = "idx_kb_vector_status", columnList = "vectorStatus")
        // 建议补充：@Index(name = "idx_kb_question_gen_status", columnList = "questionGenStatus")
})
// TODO: 重命名为 KnowledgeBase（注意同步 @Entity 默认名与外部引用）
public class KnowledgeBaseEntity {

    /**
     * 主键，自增。
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 引用 {@code aiprovider} 模块中的嵌入模型 ID。
     *
     * <p>跨模块仅以 ID 引用、不建 JPA 关联/FK，以避免模块间强耦合；
     * 模型删除或切换时的数据一致性由业务层保证。</p>
     */
    @Column(name = "embedding_model_id")
    private Long embeddingModelId;

    /**
     * 文件内容 SHA-256 哈希（64 位十六进制），用于识别重复上传。
     *
     * <p><b>注意</b>：唯一约束已在 {@code @Table} 的 {@code idx_kb_hash} 上声明，
     * 此处<b>不应</b>再写 {@code unique = true}，否则可能生成重复唯一索引。
     * 当前为全局唯一，多用户场景需改为 {@code (ownerId, fileHash)} 复合唯一。</p>
     */
    @Column(nullable = false, length = 64)
    private String fileHash;

    /**
     * 知识库名称（用户自定义或从文件名提取）。
     */
    @Column(nullable = false)
    private String name;

    /**
     * 分类/分组（如"Java面试"、"项目文档"等），可为空。
     */
    @Column(length = 100)
    private String category;

    /**
     * 原始文件名（用户上传时的文件名，用于展示与下载命名）。
     */
    @Column(nullable = false)
    private String originalFilename;

    /**
     * 文件大小（字节）。
     */
    private Long fileSize;

    /**
     * 文件 MIME 类型（如 {@code application/pdf}）。
     */
    private String contentType;

    /**
     * RustFS 对象存储中的文件 Key（唯一标识对象，业务应以此为准）。
     */
    @Column(length = 500)
    private String storageKey;

    /**
     * RustFS 中文件的可访问 URL。
     *
     * <p>若为<b>签名 URL</b> 会过期，仅作缓存展示用，业务访问应以 {@link #storageKey} 重新签发；
     * 若为公开永久地址可直接使用。详见存储层约定。</p>
     */
    @Column(length = 1000)
    private String storageUrl;

    /**
     * 上传时间（由 {@link #onCreate()} 初始化）。
     */
    @Column(nullable = false)
    private LocalDateTime uploadedAt;

    /**
     * 最后访问时间（读取/问答时更新，由 {@link #incrementAccessCount()} 推进）。
     */
    private LocalDateTime lastAccessedAt;

    /**
     * 累计访问次数。
     *
     * <p><b>注意</b>：当前 {@link #onCreate()} 初始化为 1，语义上创建不应算一次访问，
     * 建议改为 0。且该字段的 `++` 非线程安全，高频场景应走原子 SQL 更新。</p>
     */
    private Integer accessCount = 0;

    /**
     * 累计提问次数（用户针对此知识库发起问答的次数）。
     */
    private Integer questionCount = 0;

    // ==================== 向量化状态线 ====================

    /**
     * 向量化状态。
     *
     * <p>流转：{@code PENDING} → {@code PROCESSING} → {@code COMPLETED} / {@code FAILED}；
     * 失败可重试回 {@code PENDING}。新上传初始为 {@code PENDING}，
     * 由异步任务消费，完成后置 {@code COMPLETED} 并写入 {@link #vectorizedAt}。</p>
     */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private VectorStatus vectorStatus = VectorStatus.PENDING;

    /**
     * 向量化失败时的错误摘要（成功时为空）。
     */
    @Column(length = 500)
    private String vectorError;

    /**
     * 本次向量化产生的分块数量。
     */
    private Integer chunkCount = 0;

    /**
     * 本次向量化使用的 Chunk 策略快照（无密钥 JSON）。
     *
     * <p>{@code null} 表示旧数据，按默认策略（800 字符分块）处理。
     * 注意：当前未声明 {@code columnDefinition}，默认 {@code VARCHAR(255)}，
     * JSON 较长时可能被截断，建议改为 {@code TEXT}。</p>
     */
    @Column(name = "vector_config")
    private String vectorConfig;

    /**
     * 最近一次向量化<b>完成</b>的时间（仅终态写入时更新）。
     */
    @Column(name = "vectorized_at")
    private LocalDateTime vectorizedAt;

    /**
     * 向量化任务最后一次<b>有效进展</b>时间。
     *
     * <p>状态变化与心跳都会推进此字段。恢复调度器据此判断任务是否卡死：
     * 若 {@code PROCESSING} 且本字段超过阈值未更新，则视为卡住并触发补投。</p>
     */
    @Column(name = "vector_updated_at")
    private LocalDateTime vectorUpdatedAt;

    /**
     * 恢复调度器自动补投次数（手动重试会清零）。
     *
     * <p>与 Stream 消息的 {@code retryCount} 相互独立，分别统计"调度补投"与"消费重试"。</p>
     */
    @Column(name = "vector_recovery_count", nullable = false)
    private int vectorRecoveryCount = 0;

    /**
     * 当前 {@code PROCESSING} 执行代次（UUID 字符串）。
     *
     * <p>每次进入处理态生成新值；条件心跳与终态写入的 SQL {@code WHERE} 必须同时匹配
     * 本字段，确保旧任务无法覆盖新任务。为 {@code null} 表示当前无进行中的任务。</p>
     */
    @Column(name = "vector_attempt_id", length = 36)
    private String vectorAttemptId;

    // ==================== 问题生成状态线 ====================

    /**
     * 问题生成状态。
     *
     * <p>{@code NONE} 表示未触发；触发后与向量化类似的 {@code PENDING/PROCESSING/COMPLETED/FAILED}
     * 流转，由 {@link #questionGenTaskId} 做代次隔离。</p>
     */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private QuestionGenStatus questionGenStatus = QuestionGenStatus.NONE;

    /**
     * 问题生成失败时的错误摘要（成功时为空）。
     */
    @Column(length = 500)
    private String questionGenError;

    /**
     * 问题生成任务 ID（代次标识，UUID 字符串）。
     *
     * <p>用于幂等判断：终态写入必须匹配本 ID，防止旧任务覆盖新任务结果。</p>
     */
    @Column(length = 36)
    private String questionGenTaskId;

    /**
     * 问题生成参数快照（不包含 Prompt、上下文或密钥），JSON 文本。
     */
    @Column(columnDefinition = "TEXT")
    private String questionGenConfig;

    /**
     * 问题生成结果摘要（如生成 N 条、跳过 M 条的原因说明）。
     */
    @Column(length = 500)
    private String questionGenMessage;

    /**
     * 本次问题生成实际入库的问答对数量。
     */
    private Integer questionGenSavedCount = 0;

    /**
     * 本次问题生成因重复/无效被跳过的问答对数量。
     */
    private Integer questionGenSkippedCount = 0;

    /**
     * 问题生成任务最后一次有效进展时间（心跳与状态变化均推进）。
     */
    private LocalDateTime questionGenUpdatedAt;

    /**
     * 持久化前初始化审计字段。
     *
     * <p><b>风险提示</b>：当前实现<b>无条件覆盖</b> {@code uploadedAt}/{@code lastAccessedAt}/{@code accessCount}，
     * 会冲掉业务层显式设置的值（如导入历史数据时指定原始上传时间）。
     * 建议改为判空赋值：{@code if (uploadedAt == null) uploadedAt = now();}。
     * 另 {@code accessCount = 1} 语义存疑，创建时通常应为 0。</p>
     */
    @PrePersist
    protected void onCreate() {
        uploadedAt = LocalDateTime.now();
        lastAccessedAt = LocalDateTime.now();
        accessCount = 1;
    }

    /**
     * 记录一次访问：访问次数 +1，并刷新最后访问时间。
     *
     * <p><b>注意</b>：本方法仅修改内存字段，需在外层事务提交/flush 后落库；
     * 且 {@code accessCount++} 为 read-modify-write，<b>非线程安全</b>，并发访问会丢更新，
     * 全量 save 还可能覆盖其他字段。高并发场景应改为原子 SQL：
     * {@code UPDATE knowledge_bases SET access_count = access_count + 1, last_accessed_at = now() WHERE id = ?}。</p>
     */
    public void incrementAccessCount() {
        this.accessCount++;
        this.lastAccessedAt = LocalDateTime.now();
    }
}
