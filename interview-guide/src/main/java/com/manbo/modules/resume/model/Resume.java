package com.manbo.modules.resume.model;

import com.manbo.common.model.AsyncTaskStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 简历实体
 */
@Getter
@Setter
@Entity
@Table(name = "resumes", uniqueConstraints = {
        @UniqueConstraint(name = "uk_resumes_user_file_hash", columnNames = {"user_id", "file_hash"})
}, indexes = {
        @Index(name = "idx_resumes_user_uploaded", columnList = "user_id,uploaded_at")
})
public class Resume {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    // 文件内容的SHA-256哈希值（按用户去重，去掉 unique = true）
    @Column(nullable = false, length = 64)
    private String fileHash;
    
    // 原始文件名
    @Column(nullable = false)
    private String originalFilename;
    
    // 文件大小（字节）
    private Long fileSize;
    
    // 文件类型
    private String contentType;
    
    // RustFS存储的文件Key
    @Column(length = 500)
    private String storageKey;
    
    // RustFS存储的文件URL
    @Column(length = 1000)
    private String storageUrl;
    
    // 解析后的简历文本
    @Column(columnDefinition = "TEXT")
    private String resumeText;
    
    // 上传时间
    @Column(nullable = false)
    private LocalDateTime uploadedAt;
    
    // 最后访问时间
    private LocalDateTime lastAccessedAt;
    
    // 访问次数
    private Integer accessCount = 0;

    // 分析状态（新上传时为 PENDING，异步分析完成后变为 COMPLETED）
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private AsyncTaskStatus analyzeStatus = AsyncTaskStatus.PENDING;

    /**
     * 最后一次有效进展时间（状态变化与心跳都推进），用于卡住任务恢复判定。
     */
    @jakarta.persistence.Column(name = "analyze_updated_at")
    private java.time.LocalDateTime analyzeUpdatedAt;

    /**
     * 恢复调度器自动补投次数（手动重试清零），与 Stream retryCount 独立。
     */
    @jakarta.persistence.Column(name = "analyze_recovery_count", nullable = false)
    private int analyzeRecoveryCount = 0;

    /**
     * 当前 PROCESSING 执行代次；条件心跳和终态写入必须同时匹配该值。
     */
    @Column(name = "analyze_attempt_id", length = 36)
    private String analyzeAttemptId;

    // 分析错误信息（失败时记录）
    @Column(length = 500)
    private String analyzeError;
    
    @PrePersist
    protected void onCreate() {
        uploadedAt = LocalDateTime.now();
        lastAccessedAt = LocalDateTime.now();
        accessCount = 1;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public void setOriginalFilename(String originalFilename) {
        this.originalFilename = originalFilename;
    }

    public void setStorageKey(String storageKey) {
        this.storageKey = storageKey;
    }

    public void setResumeText(String resumeText) {
        this.resumeText = resumeText;
    }

    public void incrementAccessCount() {
        this.accessCount++;
        this.lastAccessedAt = LocalDateTime.now();
    }
}
