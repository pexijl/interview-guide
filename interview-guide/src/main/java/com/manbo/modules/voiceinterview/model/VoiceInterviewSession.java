package com.manbo.modules.voiceinterview.model;

import com.manbo.common.model.AsyncTaskStatus;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 语音面试会话实体，对应表 {@code voice_interview_sessions}。
 * <p>
 * 一行记录代表一次语音面试会话，承载三类信息：
 * <ul>
 *   <li><b>面试配置</b>：面试技能（{@code skillId}）、难度、自定义 JD、关联简历，
 *       以及四个面试环节（自我介绍 / 技术 / 项目 / HR）的开关。</li>
 *   <li><b>面试过程</b>：当前所处环节（{@code currentPhase}）、会话状态（{@code status}）、
 *       起止时间与暂停/恢复时间点。</li>
 *   <li><b>评估任务</b>：会话结束后触发的异步评分任务状态与失败原因。</li>
 * </ul>
 * <p>
 * 环节开关同时决定面试的流转顺序：按 INTRO → TECH → PROJECT → HR 依次推进，
 * 被关闭的环节会被跳过，全部关闭时直接进入 COMPLETED。
 */
@Entity
@Table(name = "voice_interview_sessions")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VoiceInterviewSession {

    /**
     * 主键，数据库自增
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 面试者用户标识
     */
    @Column(name = "user_id")
    private String userId;

    /**
     * 兼容字段：当前创建会话时写入的是生效的技能 ID（与 {@link #skillId} 同值），并非真正的面试角色。
     * 数据库约束为非空。
     */
    @Column(name = "role_type", nullable = false)
    private String roleType;

    /**
     * 面试技能模板 ID，决定题目与提示词模板，默认 "java-backend"
     */
    @Column(name = "skill_id", length = 64)
    @Builder.Default
    private String skillId = "java-backend";

    /**
     * 面试难度，如 "junior" / "mid" / "senior"，默认 "mid"
     */
    @Column(name = "difficulty", length = 16)
    @Builder.Default
    private String difficulty = "mid";

    /**
     * 用户自定义 JD 文本，作为额外岗位要求注入提示词，可为空
     */
    @Column(name = "custom_jd_text", columnDefinition = "TEXT")
    private String customJdText;

    /**
     * 关联简历 ID，为空时提示词不注入简历正文
     */
    @Column(name = "resume_id")
    private Long resumeId;

    /**
     * 是否开启自我介绍环节，默认开启
     */
    @Column(name = "intro_enabled")
    @Builder.Default
    private Boolean introEnabled = true;

    /**
     * 是否开启技术问题环节，默认开启
     */
    @Column(name = "tech_enabled")
    @Builder.Default
    private Boolean techEnabled = true;

    /**
     * 是否开启项目经历环节，默认开启
     */
    @Column(name = "project_enabled")
    @Builder.Default
    private Boolean projectEnabled = true;

    /**
     * 是否开启 HR 面环节，默认开启
     */
    @Column(name = "hr_enabled")
    @Builder.Default
    private Boolean hrEnabled = true;

    /**
     * 本次会话使用的 AI 供应商 ID，为空时由供应商注册表回退到默认供应商
     */
    @Column(name = "ai_provider", length = 50)
    private String aiProvider;

    /**
     * 当前所处的面试环节，枚举以字符串形式落库
     */
    @Column(name = "current_phase")
    @Enumerated(EnumType.STRING)
    private InterviewPhase currentPhase;

    /**
     * 会话状态，默认进行中
     */
    @Column(name = "status")
    @Enumerated(EnumType.STRING)
    @Builder.Default
    private VoiceInterviewSessionStatus status = VoiceInterviewSessionStatus.IN_PROGRESS;

    /**
     * 计划面试时长，单位：分钟，默认 30
     */
    @Column(name = "planned_duration")
    @Builder.Default
    private Integer plannedDuration = 30;

    /**
     * 实际面试时长，单位：秒（会话结束时按 {@code startTime} 到当前时间的秒差写入）。
     * <p>注意：与 {@link #plannedDuration}（分钟）单位不一致，读取时需自行换算。
     */
    @Column(name = "actual_duration")
    private Integer actualDuration;

    /**
     * 会话开始时间，创建会话时写入
     */
    @Column(name = "start_time")
    private LocalDateTime startTime;

    /**
     * 会话结束时间，会话结束（进入 COMPLETED）时写入
     */
    @Column(name = "end_time")
    private LocalDateTime endTime;

    /**
     * 创建时间，由 {@link #onCreate()} 维护
     */
    @Column(name = "created_at")
    private LocalDateTime createdAt;

    /**
     * 最后更新时间，由 {@link #onUpdate()} 维护
     */
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /**
     * 最近一次暂停时间，会话转为 PAUSED 时写入
     */
    @Column(name = "paused_at")
    private LocalDateTime pausedAt;

    /**
     * 最近一次恢复时间，会话从 PAUSED 恢复为进行中时写入
     */
    @Column(name = "resumed_at")
    private LocalDateTime resumedAt;

    /**
     * 评估任务状态。
     * <p>会话结束时尚未触发评估为 PENDING，随后由异步评估流程推进到 PROCESSING，
     * 最终为 COMPLETED 或 FAILED。
     */
    @Column(name = "evaluate_status")
    @Enumerated(EnumType.STRING)
    private AsyncTaskStatus evaluateStatus;

    /**
     * 评估失败原因，如「评估超时，请重新触发」，评估成功时为空
     */
    @Column(name = "evaluate_error", length = 500)
    private String evaluateError;

    /**
     * 更新前回调：自动维护最后更新时间
     */
    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }

    /**
     * 持久化前回调：自动初始化创建时间、更新时间与开始时间
     */
    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
        this.startTime = LocalDateTime.now();
    }

    /**
     * 面试环节。
     * <p>按 INTRO → TECH → PROJECT → HR 的顺序推进，落在 {@code voice_interview_sessions.current_phase}。
     */
    public enum InterviewPhase {
        /**
         * 自我介绍环节
         */
        INTRO,
        /**
         * 技术问题环节
         */
        TECH,
        /**
         * 项目经历环节
         */
        PROJECT,
        /**
         * HR 面环节
         */
        HR,
        /**
         * 全部环节结束
         */
        COMPLETED
    }
}
