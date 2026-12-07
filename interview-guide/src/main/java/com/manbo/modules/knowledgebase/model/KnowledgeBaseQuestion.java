package com.manbo.modules.knowledgebase.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@Entity
@Table(name = "knowledge_base_questions", indexes = {
        @Index(name = "idx_kb_question_kb_status", columnList = "knowledge_base_id,status"),
        @Index(name = "idx_kb_question_skill_difficulty", columnList = "skill_id,difficulty")
})
public class KnowledgeBaseQuestion {

    // 兼容旧面试会话表的 skill_id 非空约束，知识库题目固定写这个默认值
    public static final String DEFAULT_SKILL_ID = "knowledge-base";
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "knowledge_base_id", nullable = false)
    private KnowledgeBase knowledgeBase;
    @Column(name = "knowledge_base_id", insertable = false, updatable = false)
    private Long knowledgeBaseId;
    @Column(name = "skill_id", nullable = false, length = 64)
    private String skillId = DEFAULT_SKILL_ID;

    @Column(length = 16)
    private String difficulty;

    @Column(length = 64)
    private String type;

    // 面试方向，由模型生成（例如"整洁架构"/"Redis"/"测试策略"），用于筛选和开始面试
    @Column(length = 64)
    private String category;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String question;

    @Column(length = 300)
    private String topicSummary;

    @Column(columnDefinition = "TEXT")
    private String referenceAnswer;

    @Column(columnDefinition = "TEXT")
    private String keyPointsJson;

    @Column(columnDefinition = "TEXT")
    private String scoringRubric;

    @Column(columnDefinition = "TEXT")
    private String followUpsJson;

    @Column(columnDefinition = "TEXT")
    private String sourceContext;

    @Column(length = 64)
    private String kbContentHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private KnowledgeBaseQuestionStatus status = KnowledgeBaseQuestionStatus.DRAFT;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

}
