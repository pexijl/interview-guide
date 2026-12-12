package com.manbo.modules.interview.service;

import com.manbo.common.constant.CommonConstants.InterviewDefaults;
import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.common.model.AsyncTaskStatus;
import com.manbo.common.model.SessionStatus;
import com.manbo.infrastructure.redis.RedisService;
import com.manbo.modules.auth.security.ResourceOwnershipGuard;
import com.manbo.modules.interview.cache.InterviewSessionCache;
import com.manbo.modules.interview.cache.InterviewSessionCache.CachedSession;
import com.manbo.modules.interview.dto.*;
import com.manbo.modules.interview.model.InterviewAnswer;
import com.manbo.modules.interview.model.InterviewSession;
import com.manbo.modules.interview.stream.EvaluateStreamProducer;
import com.manbo.modules.resume.service.ResumePersistenceService;
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DisplayName("面试会话管理服务")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InterviewSessionServiceTest {

    private static final String LOCK_PREFIX = "interview:create:1:";
    private static final String RESULT_PREFIX = "interview:create:result:1:";
    private static final Duration RESULT_TTL = Duration.ofDays(1);
    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final List<String> lockKeys = new ArrayList<>();
    @Mock
    private InterviewQuestionService questionService;
    @Mock
    private AnswerEvaluationService evaluationService;
    @Mock
    private InterviewPersistenceService persistenceService;
    @Mock
    private InterviewSessionCache sessionCache;
    @Mock
    private EvaluateStreamProducer evaluateStreamProducer;
    @Mock
    private RedisService redisService;
    @Mock
    private ResourceOwnershipGuard ownershipGuard;
    @Mock
    private ResumePersistenceService resumePersistenceService;
    private InterviewSessionService service;

    private static void assertBusiness(ErrorCode errorCode, String message,
                                       ThrowableAssert.ThrowingCallable callable) {
        assertThatThrownBy(callable)
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> {
                    BusinessException business = (BusinessException) thrown;
                    assertThat(business.getCode()).isEqualTo(errorCode.getCode());
                    if (message != null) {
                        assertThat(business.getMessage()).isEqualTo(message);
                    }
                });
    }

    // ==================== 创建会话 - 幂等 ====================

    private static CreateInterviewRequest request(String requestId, Long resumeId, Boolean forceCreate,
                                                  String skillId, String difficulty) {
        return new CreateInterviewRequest("简历文本", 2, resumeId, forceCreate, "openai",
                skillId, difficulty, null, null, requestId);
    }

    private static List<InterviewQuestionDTO> questions(int count) {
        List<InterviewQuestionDTO> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(InterviewQuestionDTO.create(i, "问题" + i, "TYPE", "Java"));
        }
        return list;
    }

    private static InterviewAnswer answer(int questionIndex, String userAnswer) {
        InterviewAnswer answer = new InterviewAnswer();
        answer.setQuestionIndex(questionIndex);
        answer.setUserAnswer(userAnswer);
        return answer;
    }

    @BeforeEach
    void setUp() {
        service = new InterviewSessionService(
                questionService,
                evaluationService,
                persistenceService,
                sessionCache,
                jsonMapper,
                evaluateStreamProducer,
                redisService,
                ownershipGuard,
                resumePersistenceService
        );
        // 默认：锁直接放行执行
        doAnswer(invocation -> {
            lockKeys.add(invocation.getArgument(0));
            RedisService.LockedOperation<?> operation = invocation.getArgument(4);
            return operation.execute();
        }).when(redisService).executeWithLock(anyString(), anyLong(), anyLong(), any(TimeUnit.class), any());
        when(ownershipGuard.currentUserId()).thenReturn(1L);
        when(questionService.generateQuestionsBySkill(any(), any(), any(), any(), anyInt(), any(), any(), any()))
                .thenReturn(questions(2));
    }

    @Test
    @DisplayName("TC-01 携带合法 requestId 首次创建会话")
    void tc01_firstCreateWithValidRequestId() {
        String requestId = "test-req-0001";
        when(redisService.get(RESULT_PREFIX + requestId)).thenReturn(null);
        when(persistenceService.findByRequestId(requestId)).thenReturn(Optional.empty());

        InterviewSessionDTO dto = service.createSession(
                request(requestId, null, null, "java-backend", "mid"));

        assertThat(dto.status()).isEqualTo(SessionStatus.CREATED);
        assertThat(dto.sessionId()).hasSize(16).doesNotContain("-");
        assertThat(lockKeys).containsExactly(LOCK_PREFIX + requestId);
        verify(persistenceService).saveIdempotentSession(eq(dto.sessionId()), eq(null), eq(2),
                anyList(), eq("openai"), eq("java-backend"), eq("mid"), eq(requestId));
        verify(redisService).set(eq(RESULT_PREFIX + requestId), eq(dto.sessionId()), eq(RESULT_TTL));
        verify(sessionCache).saveSession(eq(dto.sessionId()),
                eq(1L),
                eq("简历文本"),
                eq(null),
                eq(null),
                eq(null),
                anyList(),
                eq(0),
                eq(SessionStatus.CREATED));
    }

    // ==================== 创建会话 - 参数校验 ====================

    @Test
    @DisplayName("TC-02 相同 requestId 重复创建命中缓存")
    void tc02_duplicateRequestIdHitsResultCache() {
        String requestId = "req-R1-0001";
        when(redisService.get(RESULT_PREFIX + requestId)).thenReturn("S1");
        when(sessionCache.getSession("S1"))
                .thenReturn(Optional.of(cached("S1", questions(2), 0, SessionStatus.CREATED)));

        InterviewSessionDTO dto = service.createSession(request(requestId, null, null, "java-backend", "mid"));

        assertThat(dto.sessionId()).isEqualTo("S1");
        assertThat(dto.status()).isEqualTo(SessionStatus.CREATED);
        verify(persistenceService, never()).findByRequestId(anyString());
        verify(persistenceService, never()).saveIdempotentSession(anyString(), any(), anyInt(),
                anyList(), any(), any(), any(), anyString());
        verify(questionService, never())
                .generateQuestionsBySkill(any(), any(), any(), any(), anyInt(), any(), any(), any());
    }

    @Test
    @DisplayName("TC-03 缓存丢失后按 requestId 从数据库恢复")
    void tc03_recoverFromDatabaseWhenCacheLost() {
        String requestId = "req-R2-0002";
        when(redisService.get(RESULT_PREFIX + requestId)).thenReturn(null);
        when(persistenceService.findByRequestId(requestId))
                .thenReturn(Optional.of(entity("S2", requestId, questions(2), SessionStatus.CREATED, 0)));
        when(sessionCache.getSession("S2"))
                .thenReturn(Optional.of(cached("S2", questions(2), 0, SessionStatus.CREATED)));

        InterviewSessionDTO dto = service.createSession(request(requestId, null, null, "java-backend", "mid"));

        assertThat(dto.sessionId()).isEqualTo("S2");
        verify(redisService).set(eq(RESULT_PREFIX + requestId), eq("S2"), eq(RESULT_TTL));
        verify(persistenceService, never()).saveIdempotentSession(anyString(), any(), anyInt(),
                anyList(), any(), any(), any(), anyString());
    }

    // ==================== 创建会话 - 业务规则 ====================

    @Test
    @DisplayName("TC-04 并发同 requestId 仅创建一个会话")
    void tc04_concurrentSameRequestIdCreatesOnce() throws Exception {
        ReentrantLock realLock = new ReentrantLock();
        Map<String, Object> redisStore = new ConcurrentHashMap<>();
        Map<String, InterviewSession> dbByRequestId = new ConcurrentHashMap<>();
        Map<String, List<InterviewQuestionDTO>> questionsBySessionId = new ConcurrentHashMap<>();

        doAnswer(invocation -> {
            lockKeys.add(invocation.getArgument(0));
            RedisService.LockedOperation<?> operation = invocation.getArgument(4);
            realLock.lock();
            try {
                return operation.execute();
            } finally {
                realLock.unlock();
            }
        }).when(redisService).executeWithLock(anyString(), anyLong(), anyLong(), any(TimeUnit.class), any());
        doAnswer(invocation -> redisStore.get((String) invocation.getArgument(0)))
                .when(redisService).get(anyString());
        doAnswer(invocation -> {
            redisStore.put(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(redisService).set(anyString(), any(), any(Duration.class));

        when(persistenceService.findByRequestId(anyString()))
                .thenAnswer(invocation -> Optional.ofNullable(dbByRequestId.get(invocation.getArgument(0))));
        when(persistenceService.saveIdempotentSession(anyString(), any(), anyInt(), anyList(),
                any(), any(), any(), anyString()))
                .thenAnswer(invocation -> {
                    String sessionId = invocation.getArgument(0);
                    String requestId = invocation.getArgument(7);
                    List<InterviewQuestionDTO> created = invocation.getArgument(3);
                    questionsBySessionId.put(sessionId, created);
                    InterviewSession saved =
                            entity(sessionId, requestId, created, SessionStatus.CREATED, 0);
                    dbByRequestId.put(requestId, saved);
                    return saved;
                });
        when(sessionCache.getSession(anyString())).thenAnswer(invocation -> {
            String sessionId = invocation.getArgument(0);
            return Optional.ofNullable(questionsBySessionId.get(sessionId))
                    .map(list -> cached(sessionId, list, 0, SessionStatus.CREATED));
        });

        CreateInterviewRequest request = request("req-R4-0004", null, null, "java-backend", "mid");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<InterviewSessionDTO> first = pool.submit(() -> {
                start.await();
                return service.createSession(request);
            });
            Future<InterviewSessionDTO> second = pool.submit(() -> {
                start.await();
                return service.createSession(request);
            });
            start.countDown();

            InterviewSessionDTO dto1 = first.get(10, TimeUnit.SECONDS);
            InterviewSessionDTO dto2 = second.get(10, TimeUnit.SECONDS);

            assertThat(dto1.sessionId()).isEqualTo(dto2.sessionId());
            assertThat(dbByRequestId).hasSize(1);
            verify(persistenceService, times(1)).saveIdempotentSession(anyString(), any(), anyInt(),
                    anyList(), any(), any(), any(), anyString());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("TC-05 落库异常且并发已创建时返回对方会话")
    void tc05_persistConflictReturnsConcurrentSession() {
        String requestId = "req-R5-0005";
        when(redisService.get(RESULT_PREFIX + requestId)).thenReturn(null);
        when(persistenceService.findByRequestId(requestId)).thenReturn(
                Optional.empty(),
                Optional.of(entity("S-other", requestId, questions(2), SessionStatus.CREATED, 0)));
        when(persistenceService.saveIdempotentSession(anyString(), any(), anyInt(), anyList(),
                any(), any(), any(), anyString()))
                .thenThrow(new RuntimeException("唯一键冲突"));
        when(sessionCache.getSession("S-other"))
                .thenReturn(Optional.of(cached("S-other", questions(2), 0, SessionStatus.CREATED)));

        InterviewSessionDTO dto = service.createSession(request(requestId, null, null, "java-backend", "mid"));

        assertThat(dto.sessionId()).isEqualTo("S-other");
    }

    @Test
    @DisplayName("TC-06 requestId 格式非法抛出 BAD_REQUEST")
    void tc06_invalidRequestIdRejected() {
        assertBusiness(ErrorCode.BAD_REQUEST, "requestId 格式不正确",
                () -> service.createSession(request("ab", null, null, "java-backend", "mid")));
        assertBusiness(ErrorCode.BAD_REQUEST, "requestId 格式不正确",
                () -> service.createSession(request("abc!@#$%xyz", null, null, "java-backend", "mid")));

        verify(redisService, never())
                .executeWithLock(anyString(), anyLong(), anyLong(), any(TimeUnit.class), any());
        verify(persistenceService, never())
                .saveSession(anyString(), any(), anyInt(), anyList(), any(), any(), any());
        verify(persistenceService, never()).saveIdempotentSession(anyString(), any(), anyInt(),
                anyList(), any(), any(), any(), anyString());
    }

    // ==================== 知识库创建会话 ====================

    @Test
    @DisplayName("TC-07 requestId 为空或全空格走非幂等路径")
    void tc07_blankRequestIdSkipsIdempotency() {
        InterviewSessionDTO first = service.createSession(request(null, null, null, "java-backend", "mid"));
        InterviewSessionDTO second = service.createSession(request("   ", null, null, "java-backend", "mid"));

        assertThat(first.status()).isEqualTo(SessionStatus.CREATED);
        assertThat(second.sessionId()).isNotEqualTo(first.sessionId());
        verify(redisService, never())
                .executeWithLock(anyString(), anyLong(), anyLong(), any(TimeUnit.class), any());
        verify(redisService, never()).get(anyString());
        verify(redisService, never()).set(anyString(), any(), any(Duration.class));
        verify(persistenceService, times(2))
                .saveSession(anyString(), any(), anyInt(), anyList(), any(), any(), any());
        verify(persistenceService, never()).saveIdempotentSession(anyString(), any(), anyInt(),
                anyList(), any(), any(), any(), anyString());
    }

    // ==================== 会话查询与恢复 ====================

    @Test
    @DisplayName("TC-08 存在未完成会话且未强制创建时返回现有会话")
    void tc08_returnsUnfinishedSession() {
        when(sessionCache.findUnfinishedSessionId(100L)).thenReturn(Optional.empty());
        when(persistenceService.findUnfinishedSession(100L))
                .thenReturn(Optional.of(entity("S3", null, questions(3), SessionStatus.IN_PROGRESS, 1)));
        when(persistenceService.findAnswersBySessionId("S3")).thenReturn(List.of());
        when(sessionCache.getSession("S3"))
                .thenReturn(Optional.of(cached("S3", questions(3), 1, SessionStatus.IN_PROGRESS)));

        InterviewSessionDTO dto = service.createSession(request(null, 100L, null, "java-backend", "mid"));

        assertThat(dto.sessionId()).isEqualTo("S3");
        assertThat(dto.status()).isEqualTo(SessionStatus.IN_PROGRESS);
        assertThat(dto.currentQuestionIndex()).isEqualTo(1);
        verify(questionService, never())
                .generateQuestionsBySkill(any(), any(), any(), any(), anyInt(), any(), any(), any());
        verify(persistenceService, never())
                .saveSession(anyString(), any(), anyInt(), anyList(), any(), any(), any());
    }

    @Test
    @DisplayName("TC-09 存在未完成会话但 forceCreate=true 时创建全新会话")
    void tc09_forceCreateSkipsUnfinishedCheck() {
        InterviewSessionDTO dto = service.createSession(request(null, 100L, true, "java-backend", "mid"));

        assertThat(dto.sessionId()).hasSize(16).doesNotContain("-");
        assertThat(dto.status()).isEqualTo(SessionStatus.CREATED);
        assertThat(dto.currentQuestionIndex()).isZero();
        verify(sessionCache, never()).findUnfinishedSessionId(anyLong());
        verify(persistenceService, never()).findUnfinishedSession(anyLong());
        verify(persistenceService).saveSession(eq(dto.sessionId()), eq(100L), eq(2), anyList(),
                eq("openai"), eq("java-backend"), eq("mid"));
    }

    @Test
    @DisplayName("TC-10 skillId 与 difficulty 缺省取默认值")
    void tc10_defaultsForSkillAndDifficulty() {
        InterviewSessionDTO dto = service.createSession(request(null, null, null, null, null));

        assertThat(dto.status()).isEqualTo(SessionStatus.CREATED);
        verify(questionService).generateQuestionsBySkill(eq("openai"), eq(InterviewDefaults.SKILL_ID),
                eq(InterviewDefaults.DIFFICULTY), eq("简历文本"), eq(2), anyList(), eq(null), eq(null));
        verify(persistenceService).saveSession(anyString(), eq(null), eq(2), anyList(), eq("openai"),
                eq(InterviewDefaults.SKILL_ID), eq(InterviewDefaults.DIFFICULTY));
    }

    // ==================== 答题流程 ====================

    @Test
    @DisplayName("TC-11 题目列表为空或 null 时拒绝创建")
    void tc11_createFromQuestionsRejectsEmpty() {
        assertBusiness(ErrorCode.INTERVIEW_QUESTION_NOT_FOUND, "面试题目不能为空",
                () -> service.createSessionFromQuestions(null, "openai", "java-backend", "mid", 1L, "MySQL"));
        assertBusiness(ErrorCode.INTERVIEW_QUESTION_NOT_FOUND, "面试题目不能为空",
                () -> service.createSessionFromQuestions(List.of(), "openai", "java-backend", "mid", 1L, "MySQL"));

        verify(persistenceService, never()).saveSession(anyString(), any(), anyInt(), anyList(),
                any(), any(), any(), anyString(), any(), any());
        verify(sessionCache, never()).saveSession(anyString(),
                anyLong(),
                any(),
                any(),
                any(),
                any(),
                anyList(),
                anyInt(),
                any());
    }

    @Test
    @DisplayName("TC-12 会话缓存与数据库均不存在时抛出 SESSION_NOT_FOUND")
    void tc12_sessionNotFound() {
        when(sessionCache.getSession("notexist123456")).thenReturn(Optional.empty());
        when(persistenceService.findBySessionId("notexist123456")).thenReturn(Optional.empty());

        assertBusiness(ErrorCode.INTERVIEW_SESSION_NOT_FOUND, null,
                () -> service.getSession("notexist123456"));
    }

    @Test
    @DisplayName("TC-13 缓存过期后从数据库恢复会话与答案")
    void tc13_restoreSessionWithAnswers() {
        List<InterviewQuestionDTO> stored = questions(3);
        List<InterviewQuestionDTO> answered = new ArrayList<>(stored);
        answered.set(0, stored.get(0).withAnswer("答案0"));
        answered.set(1, stored.get(1).withAnswer("答案1"));

        when(sessionCache.getSession("S4")).thenReturn(
                Optional.empty(),
                Optional.of(cached("S4", answered, 1, SessionStatus.IN_PROGRESS)));
        when(persistenceService.findBySessionId("S4"))
                .thenReturn(Optional.of(entity("S4", null, stored, SessionStatus.IN_PROGRESS, 1)));
        when(persistenceService.findAnswersBySessionId("S4")).thenReturn(List.of(
                answer(0, "答案0"), answer(1, "答案1"), answer(5, "越界答案")));

        InterviewSessionDTO dto = service.getSession("S4");

        assertThat(dto.questions().get(0).userAnswer()).isEqualTo("答案0");
        assertThat(dto.questions().get(1).userAnswer()).isEqualTo("答案1");
        assertThat(dto.questions().get(2).userAnswer()).isNull();
        assertThat(dto.currentQuestionIndex()).isEqualTo(1);
        assertThat(dto.status()).isEqualTo(SessionStatus.IN_PROGRESS);

        ArgumentCaptor<List<InterviewQuestionDTO>> captor = ArgumentCaptor.forClass(List.class);
        verify(sessionCache).saveSession(eq("S4"),
                eq(1L),
                eq(""),
                eq(null),
                eq(null),
                eq(null),
                captor.capture(),
                eq(1),
                eq(SessionStatus.IN_PROGRESS));
        assertThat(captor.getValue().get(0).userAnswer()).isEqualTo("答案0");
        assertThat(captor.getValue().get(1).userAnswer()).isEqualTo("答案1");
    }

    @Test
    @DisplayName("TC-14 无未完成会话时 findUnfinishedSession 与 OrThrow 行为")
    void tc14_noUnfinishedSession() {
        when(sessionCache.findUnfinishedSessionId(200L)).thenReturn(Optional.empty());
        when(persistenceService.findUnfinishedSession(200L)).thenReturn(Optional.empty());

        assertThat(service.findUnfinishedSession(200L)).isEmpty();
        assertBusiness(ErrorCode.INTERVIEW_SESSION_NOT_FOUND, "未找到未完成的面试会话",
                () -> service.findUnfinishedSessionOrThrow(200L));
    }

    // ==================== 交卷与报告 ====================

    @Test
    @DisplayName("TC-15 提交答案越界的问题索引")
    void tc15_submitAnswerOutOfRange() {
        when(sessionCache.getSession("S5"))
                .thenReturn(Optional.of(cached("S5", questions(5), 0, SessionStatus.CREATED)));

        assertBusiness(ErrorCode.INTERVIEW_QUESTION_NOT_FOUND, "无效的问题索引: -1",
                () -> service.submitAnswer(new SubmitAnswerRequest("S5", -1, "回答")));
        assertBusiness(ErrorCode.INTERVIEW_QUESTION_NOT_FOUND, "无效的问题索引: 5",
                () -> service.submitAnswer(new SubmitAnswerRequest("S5", 5, "回答")));

        verify(persistenceService, never())
                .saveAnswer(anyString(), anyInt(), any(), any(), any(), anyInt(), any());
        verify(sessionCache, never()).updateCurrentIndex(anyString(), anyInt());
    }

    @Test
    @DisplayName("TC-16 正常提交答案进入下一题")
    void tc16_submitAnswerMovesToNextQuestion() {
        when(sessionCache.getSession("S6"))
                .thenReturn(Optional.of(cached("S6", questions(5), 1, SessionStatus.CREATED)));

        SubmitAnswerResponse response =
                service.submitAnswer(new SubmitAnswerRequest("S6", 1, "测试回答"));

        assertThat(response.hasNextQuestion()).isTrue();
        assertThat(response.currentIndex()).isEqualTo(2);
        assertThat(response.totalQuestions()).isEqualTo(5);
        assertThat(response.nextQuestion().questionIndex()).isEqualTo(2);
        verify(persistenceService).saveAnswer(eq("S6"), eq(1), eq("问题1"), eq("Java"),
                eq("测试回答"), eq(0), eq(null));
        verify(persistenceService).updateCurrentQuestionIndex("S6", 2);
        verify(persistenceService).updateSessionStatus("S6", SessionStatus.IN_PROGRESS);
        verify(sessionCache).updateCurrentIndex("S6", 2);

        ArgumentCaptor<List<InterviewQuestionDTO>> captor = ArgumentCaptor.forClass(List.class);
        verify(sessionCache).updateQuestions(eq("S6"), captor.capture());
        assertThat(captor.getValue().get(1).userAnswer()).isEqualTo("测试回答");
        verify(evaluateStreamProducer, never()).sendEvaluateTask(anyString());
    }

    // ==================== 辅助方法 ====================

    @Test
    @DisplayName("TC-17 提交最后一题自动完成并触发评估")
    void tc17_submitLastQuestionCompletesAndEnqueues() {
        when(sessionCache.getSession("S7"))
                .thenReturn(Optional.of(cached("S7", questions(5), 4, SessionStatus.IN_PROGRESS)));

        SubmitAnswerResponse response =
                service.submitAnswer(new SubmitAnswerRequest("S7", 4, "最后一题"));

        assertThat(response.hasNextQuestion()).isFalse();
        assertThat(response.nextQuestion()).isNull();
        assertThat(response.currentIndex()).isEqualTo(5);
        verify(persistenceService).updateSessionStatus("S7", SessionStatus.COMPLETED);
        verify(sessionCache).updateSessionStatus("S7", SessionStatus.COMPLETED);
        verify(persistenceService).updateEvaluateStatus("S7", AsyncTaskStatus.PENDING, null);
        verify(evaluateStreamProducer).sendEvaluateTask("S7");
    }

    @Test
    @DisplayName("TC-18 答案落库失败的错误转换")
    void tc18_answerPersistFailureConverted() {
        when(sessionCache.getSession("S8"))
                .thenReturn(Optional.of(cached("S8", questions(5), 0, SessionStatus.CREATED)));
        when(persistenceService.saveAnswer(anyString(), anyInt(), any(), any(), any(), anyInt(), any()))
                .thenThrow(new RuntimeException("db down"));

        assertBusiness(ErrorCode.INTERVIEW_ANSWER_SAVE_FAILED, "保存答案失败，请稍后重试",
                () -> service.submitAnswer(new SubmitAnswerRequest("S8", 0, "回答")));

        verify(sessionCache, never()).updateCurrentIndex(anyString(), anyInt());
        verify(sessionCache, never()).updateQuestions(anyString(), anyList());
    }

    @Test
    @DisplayName("TC-19 提前交卷的状态控制与评估触发")
    void tc19_completeInterview() {
        when(sessionCache.getSession("S9")).thenReturn(
                Optional.of(cached("S9", questions(5), 2, SessionStatus.IN_PROGRESS)),
                Optional.of(cached("S9", questions(5), 2, SessionStatus.COMPLETED)));

        service.completeInterview("S9");

        verify(sessionCache).updateSessionStatus("S9", SessionStatus.COMPLETED);
        verify(persistenceService).updateSessionStatus("S9", SessionStatus.COMPLETED);
        verify(persistenceService).updateEvaluateStatus("S9", AsyncTaskStatus.PENDING, null);
        verify(evaluateStreamProducer).sendEvaluateTask("S9");

        assertBusiness(ErrorCode.INTERVIEW_ALREADY_COMPLETED, null,
                () -> service.completeInterview("S9"));
    }

    @Test
    @DisplayName("TC-20 未完成面试生成报告被拒绝，完成后正常生成")
    void tc20_generateReport() {
        InterviewReportDTO report = new InterviewReportDTO("S10", 5, 80, List.of(), List.of(),
                "总评", List.of(), List.of(), List.of());
        InterviewSession entity = entity("S10", null, questions(5), SessionStatus.COMPLETED, 5);
        entity.setAiProvider("openai");

        when(sessionCache.getSession("S10")).thenReturn(
                Optional.of(cached("S10", questions(5), 2, SessionStatus.IN_PROGRESS)),
                Optional.of(cached("S10", questions(5), 5, SessionStatus.COMPLETED)));
        when(persistenceService.findBySessionId("S10")).thenReturn(Optional.of(entity));
        when(evaluationService.evaluateInterview(eq("openai"), eq("S10"), eq(""), anyList()))
                .thenReturn(report);
        doThrow(new RuntimeException("save failed")).when(persistenceService).saveReport(eq("S10"), any());

        assertBusiness(ErrorCode.INTERVIEW_NOT_COMPLETED, "面试尚未完成，无法生成报告",
                () -> service.generateReport("S10"));

        InterviewReportDTO result = service.generateReport("S10");

        assertThat(result).isEqualTo(report);
        verify(evaluationService).evaluateInterview(eq("openai"), eq("S10"), eq(""), anyList());
        verify(persistenceService).saveReport(eq("S10"), eq(report));
    }

    private CachedSession cached(String sessionId, List<InterviewQuestionDTO> questions,
                                 int currentIndex, SessionStatus status) {
        return new CachedSession(sessionId,
                1L,
                "",
                null,
                null,
                null,
                questions,
                currentIndex,
                status,
                jsonMapper);
    }

    private InterviewSession entity(String sessionId, String requestId,
                                    List<InterviewQuestionDTO> questions, SessionStatus status,
                                    int currentIndex) {
        InterviewSession entity = new InterviewSession();
        entity.setSessionId(sessionId);
        entity.setUserId(1L);
        entity.setRequestId(requestId);
        entity.setQuestionsJson(jsonMapper.writeValueAsString(questions));
        entity.setStatus(status);
        entity.setCurrentQuestionIndex(currentIndex);
        return entity;
    }
}
