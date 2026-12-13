package com.manbo.modules.interview.service;


import com.manbo.common.constant.CommonConstants.InterviewDefaults;
import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.common.model.AsyncTaskStatus;
import com.manbo.common.model.SessionStatus;
import com.manbo.modules.auth.security.ResourceOwnershipGuard;
import com.manbo.modules.interview.dto.InterviewQuestionDTO;
import com.manbo.modules.interview.dto.InterviewReportDTO;
import com.manbo.modules.interview.model.HistoricalQuestion;
import com.manbo.modules.interview.model.InterviewAnswer;
import com.manbo.modules.interview.model.InterviewSession;
import com.manbo.modules.interview.repository.InterviewAnswerRepository;
import com.manbo.modules.interview.repository.InterviewSessionRepository;
import com.manbo.modules.resume.model.Resume;
import com.manbo.modules.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/**
 * 面试持久化服务
 * 面试会话和答案的持久化
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InterviewPersistenceService {

    private static final int MAX_HISTORICAL_QUESTIONS = 60;
    private final InterviewSessionRepository sessionRepository;
    private final InterviewAnswerRepository answerRepository;
    private final ResumeRepository resumeRepository;
    private final JsonMapper jsonMapper;
    private final ResourceOwnershipGuard ownershipGuard;

    /**
     * 保存新的面试会话（支持可选简历）
     */
    @Transactional(rollbackFor = Exception.class)
    public InterviewSession saveSession(String sessionId, Long resumeId,
                                        int totalQuestions,
                                        List<InterviewQuestionDTO> questions,
                                        String aiProvider,
                                        String skillId,
                                        String difficulty) {
        return saveSession(sessionId, resumeId, totalQuestions, questions, aiProvider, skillId, difficulty,
                "NORMAL", null, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public InterviewSession saveSession(String sessionId, Long resumeId,
                                        int totalQuestions,
                                        List<InterviewQuestionDTO> questions,
                                        String aiProvider,
                                        String skillId,
                                        String difficulty,
                                        String sourceType,
                                        Long knowledgeBaseId,
                                        String interviewCategory) {
        return saveSessionInternal(sessionId, resumeId, totalQuestions, questions, aiProvider,
                skillId, difficulty, sourceType, knowledgeBaseId, interviewCategory, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public InterviewSession saveIdempotentSession(String sessionId, Long resumeId,
                                                  int totalQuestions,
                                                  List<InterviewQuestionDTO> questions,
                                                  String aiProvider,
                                                  String skillId,
                                                  String difficulty,
                                                  String requestId) {
        return saveSessionInternal(sessionId, resumeId, totalQuestions, questions, aiProvider,
                skillId, difficulty, "NORMAL", null, null, requestId);
    }

    private InterviewSession saveSessionInternal(
            String sessionId,
            Long resumeId,
            int totalQuestions,
            List<InterviewQuestionDTO> questions,
            String aiProvider,
            String skillId,
            String difficulty,
            String sourceType,
            Long knowledgeBaseId,
            String interviewCategory,
            String requestId) {
        try {
            Long currentUserId = ownershipGuard.currentUserId();
            InterviewSession session = new InterviewSession();
            session.setSessionId(sessionId);
            session.setUserId(currentUserId);
            session.setRequestId(requestId);
            session.setTotalQuestions(totalQuestions);
            session.setCurrentQuestionIndex(0);
            session.setStatus(SessionStatus.CREATED);
            session.setQuestionsJson(jsonMapper.writeValueAsString(questions));
            session.setAiProvider(aiProvider != null ? aiProvider : "default");
            session.setSkillId(skillId != null ? skillId : InterviewDefaults.SKILL_ID);
            session.setDifficulty(difficulty != null ? difficulty : InterviewDefaults.DIFFICULTY);
            session.setSourceType(sourceType != null ? sourceType : "NORMAL");
            session.setKnowledgeBaseId(knowledgeBaseId);
            session.setInterviewCategory(interviewCategory);

            // 简历可选：有 resumeId 则必须存在且归当前用户所有
            if (resumeId != null) {
                Resume resume = resumeRepository.findById(resumeId)
                        .orElseThrow(() -> new BusinessException(ErrorCode.RESUME_NOT_FOUND));
                ownershipGuard.assertOwnerOrAdmin(resume.getUserId(), "简历");
                session.setResume(resume);
            }

            InterviewSession saved = sessionRepository.save(session);
            log.info("面试会话已保存: sessionId={}, skillId={}, resumeId={}, sourceType={}",
                    sessionId, skillId, resumeId, session.getSourceType());

            return saved;
        } catch (JacksonException e) {
            log.error("序列化问题列表失败: {}", e.getMessage(), e);
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "保存会话失败");
        }
    }

    /**
     * 更新会话状态
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateSessionStatus(String sessionId, SessionStatus status) {
        Optional<InterviewSession> sessionOpt = sessionRepository.findBySessionId(sessionId);
        if (sessionOpt.isPresent()) {
            InterviewSession session = sessionOpt.get();
            session.setStatus(status);
            if (status == SessionStatus.COMPLETED) {
                session.setCompletedAt(LocalDateTime.now());
            }
            sessionRepository.save(session);
        }
    }

    /**
     * 更新评估状态
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateEvaluateStatus(String sessionId, AsyncTaskStatus status, String error) {
        Optional<InterviewSession> sessionOpt = sessionRepository.findBySessionId(sessionId);
        if (sessionOpt.isPresent()) {
            InterviewSession session = sessionOpt.get();
            session.setEvaluateStatus(status);
            if (error != null) {
                session.setEvaluateError(error.length() > 500 ? error.substring(0, 500) : error);
            } else {
                session.setEvaluateError(null);
            }
            sessionRepository.save(session);
            log.debug("评估状态已更新: sessionId={}, status={}", sessionId, status);
        }
    }

    /**
     * 更新当前问题索引
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateCurrentQuestionIndex(String sessionId, int index) {
        Optional<InterviewSession> sessionOpt = sessionRepository.findBySessionId(sessionId);
        if (sessionOpt.isPresent()) {
            InterviewSession session = sessionOpt.get();
            session.setCurrentQuestionIndex(index);
            session.setStatus(SessionStatus.IN_PROGRESS);
            sessionRepository.save(session);
        }
    }

    /**
     * 保存面试答案
     */
    @Transactional(rollbackFor = Exception.class)
    public InterviewAnswer saveAnswer(String sessionId, int questionIndex,
                                      String question, String category,
                                      String userAnswer, int score, String feedback) {
        Optional<InterviewSession> sessionOpt = sessionRepository.findBySessionId(sessionId);
        if (sessionOpt.isEmpty()) {
            throw new BusinessException(ErrorCode.INTERVIEW_SESSION_NOT_FOUND);
        }

        InterviewAnswer answer = answerRepository
                .findBySession_SessionIdAndQuestionIndex(sessionId, questionIndex)
                .orElseGet(() -> {
                    InterviewAnswer created = new InterviewAnswer();
                    created.setSession(sessionOpt.get());
                    created.setQuestionIndex(questionIndex);
                    return created;
                });

        answer.setQuestion(question);
        answer.setCategory(category);
        answer.setUserAnswer(userAnswer);
        answer.setScore(score);
        answer.setFeedback(feedback);

        InterviewAnswer saved = answerRepository.save(answer);
        log.info("面试答案已保存: sessionId={}, questionIndex={}, score={}",
                sessionId, questionIndex, score);

        return saved;
    }

    /**
     * 保存面试报告
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveReport(String sessionId, InterviewReportDTO report) {
        try {
            Optional<InterviewSession> sessionOpt = sessionRepository.findBySessionId(sessionId);
            if (sessionOpt.isEmpty()) {
                log.warn("会话不存在: {}", sessionId);
                return;
            }

            InterviewSession session = sessionOpt.get();
            session.setOverallScore(report.overallScore());
            session.setOverallFeedback(report.overallFeedback());
            session.setStrengthsJson(jsonMapper.writeValueAsString(report.strengths()));
            session.setImprovementsJson(jsonMapper.writeValueAsString(report.improvements()));
            session.setReferenceAnswersJson(jsonMapper.writeValueAsString(report.referenceAnswers()));
            // 首次评估写入交卷时间；重新生成评估时保留原始交卷时间
            if (session.getCompletedAt() == null) {
                session.setCompletedAt(LocalDateTime.now());
            }

            sessionRepository.save(session);

            // 查询已存在的答案，建立索引
            List<InterviewAnswer> existingAnswers = answerRepository.findBySession_SessionIdOrderByQuestionIndex(sessionId);
            java.util.Map<Integer, InterviewAnswer> answerMap = existingAnswers.stream()
                    .collect(java.util.stream.Collectors.toMap(
                            InterviewAnswer::getQuestionIndex,
                            a -> a,
                            (a1, a2) -> a1
                    ));

            // 建立参考答案索引
            java.util.Map<Integer, InterviewReportDTO.ReferenceAnswer> refAnswerMap = report.referenceAnswers().stream()
                    .collect(java.util.stream.Collectors.toMap(
                            InterviewReportDTO.ReferenceAnswer::questionIndex,
                            r -> r,
                            (r1, r2) -> r1
                    ));

            List<InterviewAnswer> answersToSave = new java.util.ArrayList<>();

            // 遍历所有评估结果，更新或创建答案记录
            for (InterviewReportDTO.QuestionEvaluation eval : report.questionDetails()) {
                InterviewAnswer answer = answerMap.get(eval.questionIndex());

                if (answer == null) {
                    // 未回答的题目，创建新记录
                    answer = new InterviewAnswer();
                    answer.setSession(session);
                    answer.setQuestionIndex(eval.questionIndex());
                    answer.setQuestion(eval.question());
                    answer.setCategory(eval.category());
                    answer.setUserAnswer(null);  // 未回答
                    log.debug("为未回答的题目 {} 创建答案记录", eval.questionIndex());
                }

                // 更新评分和反馈
                answer.setScore(eval.score());
                answer.setFeedback(eval.feedback());

                // 设置参考答案和关键点
                InterviewReportDTO.ReferenceAnswer refAns = refAnswerMap.get(eval.questionIndex());
                if (refAns != null) {
                    answer.setReferenceAnswer(refAns.referenceAnswer());
                    if (refAns.keyPoints() != null && !refAns.keyPoints().isEmpty()) {
                        answer.setKeyPointsJson(jsonMapper.writeValueAsString(refAns.keyPoints()));
                    }
                }

                answersToSave.add(answer);
            }

            answerRepository.saveAll(answersToSave);
            log.info("面试报告已保存: sessionId={}, score={}, 答案数={}",
                    sessionId, report.overallScore(), answersToSave.size());

        } catch (JacksonException e) {
            log.error("序列化报告失败: {}", e.getMessage(), e);
        }
    }

    /**
     * 根据会话ID获取会话
     */
    public Optional<InterviewSession> findBySessionId(String sessionId) {
        return sessionRepository.findBySessionId(sessionId);
    }

    /**
     * 供用户侧单条读写调用：不存在抛 3001，非本人且非管理员抛 403
     */
    public InterviewSession getOwnedSessionOrThrow(String sessionId) {
        InterviewSession session = sessionRepository.findBySessionId(sessionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INTERVIEW_SESSION_NOT_FOUND));
        ownershipGuard.assertOwnerOrAdmin(session.getUserId(), "面试会话");
        return session;
    }

    public Optional<InterviewSession> findByRequestId(String requestId) {
        return sessionRepository.findByUserIdAndRequestId(ownershipGuard.currentUserId(), requestId);
    }

    public List<InterviewSession> findAllForCurrentUser() {
        return sessionRepository.findByUserIdOrderByCreatedAtDesc(ownershipGuard.currentUserId());
    }

    public List<com.manbo.modules.interview.dto.SessionListItemDTO> findListItemsForCurrentUser() {
        return sessionRepository.findListItemsByUserIdOrderByCreatedAtDesc(ownershipGuard.currentUserId());
    }

    public com.manbo.modules.interview.dto.InterviewEvaluateStatusDTO getOwnedEvaluateStatusOrThrow(String sessionId) {
        InterviewSessionRepository.EvaluateStatusProjection proj = sessionRepository
                .findEvaluateStatusBySessionId(sessionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INTERVIEW_SESSION_NOT_FOUND));
        ownershipGuard.assertOwnerOrAdmin(proj.getUserId(), "面试会话");
        return new com.manbo.modules.interview.dto.InterviewEvaluateStatusDTO(
                proj.getSessionId(),
                proj.getStatus(),
                proj.getEvaluateStatus(),
                proj.getEvaluateError(),
                proj.getOverallScore()
        );
    }

    /**
     * 获取简历的所有面试记录
     */
    public List<InterviewSession> findByResumeId(Long resumeId) {
        return sessionRepository.findByResumeIdOrderByCreatedAtDesc(resumeId);
    }

    /**
     * 批量统计每份简历的面试次数（列表页聚合查询，避免逐份加载会话实体）
     */
    public java.util.Map<Long, Integer> countByResumeIds(java.util.Collection<Long> resumeIds) {
        if (resumeIds == null || resumeIds.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Map<Long, Integer> result = new java.util.HashMap<>();
        for (Object[] row : sessionRepository.countByResumeIds(resumeIds)) {
            if (row[0] != null && row[1] != null) {
                result.put((Long) row[0], ((Number) row[1]).intValue());
            }
        }
        return result;
    }

    /**
     * 获取所有面试记录（按创建时间倒序）
     */
    public List<InterviewSession> findAll() {
        return sessionRepository.findAllByOrderByCreatedAtDesc();
    }

    /**
     * 删除简历的所有面试会话
     * 由于InterviewSessionEntity设置了cascade = CascadeType.ALL, orphanRemoval = true
     * 删除会话会自动删除关联的答案
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteSessionsByResumeId(Long resumeId) {
        List<InterviewSession> sessions = sessionRepository.findByResumeIdOrderByCreatedAtDesc(resumeId);
        if (!sessions.isEmpty()) {
            sessionRepository.deleteAll(sessions);
            log.info("已删除 {} 个面试会话（包含所有答案）", sessions.size());
        }
    }

    /**
     * 删除单个面试会话
     * 由于InterviewSessionEntity设置了cascade = CascadeType.ALL, orphanRemoval = true
     * 删除会话会自动删除关联的答案
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteSessionBySessionId(String sessionId) {
        InterviewSession session = getOwnedSessionOrThrow(sessionId);
        sessionRepository.delete(session);
        log.info("已删除面试会话: sessionId={}", sessionId);
    }

    /**
     * 查找未完成的面试会话（CREATED或IN_PROGRESS状态）
     */
    public Optional<InterviewSession> findUnfinishedSession(Long resumeId) {
        List<SessionStatus> unfinishedStatuses = List.of(
                SessionStatus.CREATED,
                SessionStatus.IN_PROGRESS
        );
        return sessionRepository.findFirstByUserIdAndResumeIdAndStatusInOrderByCreatedAtDesc(
                ownershipGuard.currentUserId(), resumeId, unfinishedStatuses);
    }

    /**
     * 根据会话ID查找所有答案
     */
    public List<InterviewAnswer> findAnswersBySessionId(String sessionId) {
        return answerRepository.findBySession_SessionIdOrderByQuestionIndex(sessionId);
    }

    /**
     * 获取历史提问列表（结构化，按分类压缩用）。
     * 有 resumeId 时精确匹配 resumeId + skillId；无 resumeId 时按 skillId 查全部（通用模式兜底）。
     */
    public List<HistoricalQuestion> getHistoricalQuestions(String skillId, Long resumeId) {
        Long userId = ownershipGuard.currentUserId();
        List<InterviewSession> sessions = resumeId != null
                ? sessionRepository.findTop10ByUserIdAndResumeIdAndSkillIdOrderByCreatedAtDesc(userId, resumeId, skillId)
                : sessionRepository.findTop10ByUserIdAndSkillIdOrderByCreatedAtDesc(userId, skillId);

        log.info("加载历史题目: skillId={}, resumeId={}, 查到 {} 个历史会话", skillId, resumeId, sessions.size());

        LinkedHashSet<String> seen = new LinkedHashSet<>();
        List<HistoricalQuestion> result = sessions.stream()
                .map(InterviewSession::getQuestionsJson)
                .filter(json -> json != null && !json.isEmpty())
                .flatMap(json -> {
                    try {
                        List<InterviewQuestionDTO> questions = jsonMapper.readValue(json,
                                new TypeReference<>() {
                                });
                        return questions.stream()
                                .filter(q -> !q.isFollowUp())
                                .map(q -> new HistoricalQuestion(q.question(), q.type(), q.topicSummary()));
                    } catch (Exception e) {
                        log.error("解析历史问题JSON失败", e);
                        return java.util.stream.Stream.empty();
                    }
                })
                .filter(hq -> seen.add(hq.question()))
                .limit(MAX_HISTORICAL_QUESTIONS)
                .toList();

        log.info("历史题目加载完成: 去重后 {} 道主问题，按分类: {}", result.size(),
                result.stream().collect(java.util.stream.Collectors.groupingBy(
                        hq -> hq.type() != null ? hq.type() : "GENERAL",
                        java.util.stream.Collectors.counting())));

        return result;
    }
}
