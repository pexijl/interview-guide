package com.manbo.modules.interview.model;

import com.manbo.common.model.AsyncTaskStatus;
import com.manbo.common.model.SessionStatus;
import com.manbo.modules.resume.model.Resume;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 面试会话实体
 */
@Getter
@Setter
@Entity
@Table(name = "interview_sessions", indexes = {
        @Index(name = "idx_interview_session_resume_created", columnList = "resume_id,created_at"),
        @Index(name = "idx_interview_session_resume_status_created", columnList = "resume_id,status,created_at"),
        @Index(name = "idx_interview_session_skill_created", columnList = "skillId,createdAt")
})
public class InterviewSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    // 会话ID (UUID)
    @Column(nullable = false, unique = true, length = 36)
    private String sessionId;

    // 创建请求幂等键（按用户唯一，去掉 unique = true）
    @Column(name = "request_id", length = 64)
    private String requestId;

    // 面试主题
    @Column(length = 64)
    private String skillId = "java-backend";

    // 难度级别 (junior / mid / senior)
    @Column(length = 16)
    private String difficulty = "mid";

    // 简历ID（直接映射FK列，避免LAZY加载触发额外查询）
    @Column(name = "resume_id", insertable = false, updatable = false)
    private Long resumeId;

    // 关联的简历（可选，支持无简历通用面试）
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "resume_id")
    private Resume resume;

    // 问题总数
    private Integer totalQuestions;

    // 当前问题索引
    private Integer currentQuestionIndex = 0;

    // 会话状态
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private SessionStatus status = SessionStatus.CREATED;

    // 问题列表 (JSON格式)
    @Column(columnDefinition = "TEXT")
    private String questionsJson;

    // 总分 (0-100)
    private Integer overallScore;

    // 总体评价
    @Column(columnDefinition = "TEXT")
    private String overallFeedback;

    // 优势 (JSON)
    @Column(columnDefinition = "TEXT")
    private String strengthsJson;

    // 改进建议 (JSON)
    @Column(columnDefinition = "TEXT")
    private String improvementsJson;

    // 参考答案 (JSON)
    @Column(columnDefinition = "TEXT")
    private String referenceAnswersJson;

    // 面试答案记录
    @OneToMany(mappedBy = "session", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<InterviewAnswer> answers = new ArrayList<>();

    // 创建时间
    @Column(nullable = false)
    private LocalDateTime createdAt;

    // 完成时间
    private LocalDateTime completedAt;

    // 评估状态（异步评估）
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private AsyncTaskStatus evaluateStatus;

    // 评估错误信息
    @Column(length = 500)
    private String evaluateError;

    // AI 供应商
    @Column(length = 50)
    private String aiProvider;

    // 会话来源：NORMAL / KNOWLEDGE_BASE
    @Column(length = 32)
    private String sourceType = "NORMAL";

    // 知识库面试来源知识库 ID
    private Long knowledgeBaseId;

    // 知识库面试方向（来自题库 category，普通面试为 null）
    @Column(length = 64)
    private String interviewCategory;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
