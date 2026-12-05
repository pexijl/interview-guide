package com.manbo.modules.knowledgebase.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.modules.knowledgebase.config.QuestionGenerationConfig;
import com.manbo.modules.knowledgebase.dto.QuestionGenStatusResponse;
import com.manbo.modules.knowledgebase.model.KnowledgeBaseEntity;
import com.manbo.modules.knowledgebase.model.KnowledgeBaseQuestionEntity;
import com.manbo.modules.knowledgebase.model.QuestionGenStatus;
import com.manbo.modules.knowledgebase.model.VectorStatus;
import com.manbo.modules.knowledgebase.repository.KnowledgeBaseQuestionRepository;
import com.manbo.modules.knowledgebase.repository.KnowledgeBaseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@DisplayName("知识库题目生成状态服务")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class QuestionGenStateServiceTest {

    private static final Long KB_ID = 100L;
    private static final Long MISSING_ID = 999L;
    private static final String TASK_ID = "task-0001";
    private static final String OTHER_TASK_ID = "task-0002";
    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;
    @Mock
    private KnowledgeBaseQuestionRepository questionRepository;
    private QuestionGenStateService service;
    private KnowledgeBaseEntity kb;

    private static QuestionGenerationConfig config() {
        return new QuestionGenerationConfig("mid", 5, 1, 3, "provider-x");
    }

    // ==================== createTask ====================

    @BeforeEach
    void setUp() {
        kb = new KnowledgeBaseEntity();
        kb.setId(KB_ID);
        kb.setVectorStatus(VectorStatus.COMPLETED);
        kb.setQuestionGenStatus(QuestionGenStatus.NONE);
        kb.setQuestionGenTaskId(TASK_ID);

        service = new QuestionGenStateService(knowledgeBaseRepository, questionRepository, jsonMapper);

        when(knowledgeBaseRepository.findByIdForUpdate(KB_ID)).thenReturn(Optional.of(kb));
        when(knowledgeBaseRepository.findById(KB_ID)).thenReturn(Optional.of(kb));
        when(knowledgeBaseRepository.findByIdForUpdate(MISSING_ID)).thenReturn(Optional.empty());
        when(knowledgeBaseRepository.findById(MISSING_ID)).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("TC-01 createTask：知识库不存在抛 KNOWLEDGE_BASE_NOT_FOUND 且不落库")
    void tc01_createTaskKnowledgeBaseNotFound() {
        assertThatThrownBy(() -> service.createTask(MISSING_ID, config()))
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND.getCode()));

        verify(knowledgeBaseRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = VectorStatus.class, names = {"PENDING", "PROCESSING", "FAILED"})
    @DisplayName("TC-02 createTask：向量化未完成时拒绝创建任务")
    void tc02_createTaskRequiresVectorCompleted(VectorStatus vectorStatus) {
        kb.setVectorStatus(vectorStatus);

        assertThatThrownBy(() -> service.createTask(KB_ID, config()))
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.BAD_REQUEST.getCode()))
                .hasMessageContaining("尚未完成向量化");

        verify(knowledgeBaseRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = QuestionGenStatus.class, names = {"QUEUED", "PROCESSING"})
    @DisplayName("TC-03 createTask：已有进行中的生成任务时拒绝重复提交")
    void tc03_createTaskRejectsActiveTask(QuestionGenStatus status) {
        kb.setQuestionGenStatus(status);

        assertThatThrownBy(() -> service.createTask(KB_ID, config()))
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.BAD_REQUEST.getCode()))
                .hasMessageContaining("正在生成中");

        verify(knowledgeBaseRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = QuestionGenStatus.class, names = {"NONE", "COMPLETED", "FAILED"})
    @DisplayName("TC-04 createTask：非活跃状态下创建新任务并重置旧结果")
    void tc04_createTaskResetsState(QuestionGenStatus previousStatus) {
        kb.setQuestionGenStatus(previousStatus);
        kb.setQuestionGenError("旧错误");
        kb.setQuestionGenMessage("旧消息");
        kb.setQuestionGenSavedCount(5);
        kb.setQuestionGenSkippedCount(2);

        QuestionGenStatusResponse response = service.createTask(KB_ID, config());

        assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.QUEUED);
        assertThat(kb.getQuestionGenTaskId()).isNotBlank().isNotEqualTo(TASK_ID);
        assertThat(kb.getQuestionGenError()).isNull();
        assertThat(kb.getQuestionGenMessage()).isNull();
        assertThat(kb.getQuestionGenSavedCount()).isZero();
        assertThat(kb.getQuestionGenSkippedCount()).isZero();
        assertThat(kb.getQuestionGenUpdatedAt()).isNotNull();
        assertThat(kb.getQuestionGenConfig()).contains("\"difficulty\":\"mid\"");
        verify(knowledgeBaseRepository).save(kb);

        assertThat(response.knowledgeBaseId()).isEqualTo(KB_ID);
        assertThat(response.questionGenStatus()).isEqualTo(QuestionGenStatus.QUEUED);
        assertThat(response.questionGenTaskId()).isEqualTo(kb.getQuestionGenTaskId());
        assertThat(response.questionGenConfig()).isEqualTo(config());
        assertThat(response.savedCount()).isZero();
        assertThat(response.skippedCount()).isZero();
        assertThat(response.message()).isNull();
        assertThat(response.error()).isNull();
    }

    // ==================== getStatus ====================

    @Test
    @DisplayName("TC-05 createTask：配置快照可被反序列化回原始参数")
    void tc05_createTaskConfigRoundTrip() {
        QuestionGenerationConfig config = new QuestionGenerationConfig("hard", 8, 2, 4, "provider-x");

        service.createTask(KB_ID, config);

        assertThat(jsonMapper.readValue(kb.getQuestionGenConfig(), QuestionGenerationConfig.class))
                .isEqualTo(config);
    }

    @Test
    @DisplayName("TC-06 getStatus：知识库不存在抛 KNOWLEDGE_BASE_NOT_FOUND")
    void tc06_getStatusNotFound() {
        assertThatThrownBy(() -> service.getStatus(MISSING_ID))
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND.getCode()));
    }

    @Test
    @DisplayName("TC-07 getStatus：状态与计数为空时回退 NONE / 0")
    void tc07_getStatusNullDefaults() {
        kb.setQuestionGenStatus(null);
        kb.setQuestionGenSavedCount(null);
        kb.setQuestionGenSkippedCount(null);
        kb.setQuestionGenConfig(null);

        QuestionGenStatusResponse response = service.getStatus(KB_ID);

        assertThat(response.questionGenStatus()).isEqualTo(QuestionGenStatus.NONE);
        assertThat(response.savedCount()).isZero();
        assertThat(response.skippedCount()).isZero();
        assertThat(response.questionGenConfig()).isNull();
        assertThat(response.questionGenTaskId()).isEqualTo(TASK_ID);
    }

    @Test
    @DisplayName("TC-08 getStatus：完整字段透传并解析配置快照")
    void tc08_getStatusFullFields() {
        LocalDateTime updatedAt = LocalDateTime.now().minusMinutes(3);
        kb.setQuestionGenStatus(QuestionGenStatus.COMPLETED);
        kb.setQuestionGenMessage("已生成 3 道题");
        kb.setQuestionGenSavedCount(3);
        kb.setQuestionGenSkippedCount(1);
        kb.setQuestionGenUpdatedAt(updatedAt);
        kb.setQuestionGenConfig(jsonMapper.writeValueAsString(config()));

        QuestionGenStatusResponse response = service.getStatus(KB_ID);

        assertThat(response.questionGenStatus()).isEqualTo(QuestionGenStatus.COMPLETED);
        assertThat(response.questionGenConfig()).isEqualTo(config());
        assertThat(response.savedCount()).isEqualTo(3);
        assertThat(response.skippedCount()).isEqualTo(1);
        assertThat(response.message()).isEqualTo("已生成 3 道题");
        assertThat(response.error()).isNull();
        assertThat(response.updatedAt()).isEqualTo(updatedAt);
    }

    @Test
    @DisplayName("TC-09 getStatus：配置快照为空白字符串时返回 null")
    void tc09_getStatusBlankConfig() {
        kb.setQuestionGenConfig("   ");

        assertThat(service.getStatus(KB_ID).questionGenConfig()).isNull();
    }

    // ==================== getConfig ====================

    @Test
    @DisplayName("TC-10 getStatus：配置快照非法 JSON 抛 INTERNAL_ERROR")
    void tc10_getStatusBrokenConfig() {
        kb.setQuestionGenConfig("not-a-json");

        assertThatThrownBy(() -> service.getStatus(KB_ID))
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.INTERNAL_ERROR.getCode()))
                .hasMessageContaining("解析题目生成配置失败");
    }

    @Test
    @DisplayName("TC-11 getConfig：知识库不存在抛 KNOWLEDGE_BASE_NOT_FOUND")
    void tc11_getConfigNotFound() {
        assertThatThrownBy(() -> service.getConfig(MISSING_ID, TASK_ID))
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND.getCode()));
    }

    @Test
    @DisplayName("TC-12 getConfig：taskId 不匹配抛 BAD_REQUEST（任务已失效）")
    void tc12_getConfigTaskIdMismatch() {
        kb.setQuestionGenConfig(jsonMapper.writeValueAsString(config()));

        assertThatThrownBy(() -> service.getConfig(KB_ID, OTHER_TASK_ID))
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.BAD_REQUEST.getCode()))
                .hasMessageContaining("任务已失效");
    }

    @Test
    @DisplayName("TC-13 getConfig：配置快照缺失抛 INTERNAL_ERROR")
    void tc13_getConfigMissing() {
        kb.setQuestionGenConfig(null);

        assertThatThrownBy(() -> service.getConfig(KB_ID, TASK_ID))
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.INTERNAL_ERROR.getCode()))
                .hasMessageContaining("配置不存在");
    }

    // ==================== tryMarkProcessing ====================

    @Test
    @DisplayName("TC-14 getConfig：taskId 匹配时返回解析后的配置")
    void tc14_getConfigHappyPath() {
        kb.setQuestionGenConfig(jsonMapper.writeValueAsString(config()));

        assertThat(service.getConfig(KB_ID, TASK_ID)).isEqualTo(config());
    }

    @Test
    @DisplayName("TC-15 tryMarkProcessing：QUEUED + taskId 匹配时置 PROCESSING 并清空错误")
    void tc15_tryMarkProcessingHappyPath() {
        kb.setQuestionGenStatus(QuestionGenStatus.QUEUED);
        kb.setQuestionGenError("旧错误");
        kb.setQuestionGenUpdatedAt(LocalDateTime.now().minusMinutes(10));

        assertThat(service.tryMarkProcessing(KB_ID, TASK_ID)).isTrue();

        assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.PROCESSING);
        assertThat(kb.getQuestionGenError()).isNull();
        assertThat(kb.getQuestionGenUpdatedAt()).isAfter(LocalDateTime.now().minusMinutes(1));
    }

    @Test
    @DisplayName("TC-16 tryMarkProcessing：知识库不存在或 taskId 不匹配返回 false")
    void tc16_tryMarkProcessingGuards() {
        kb.setQuestionGenStatus(QuestionGenStatus.QUEUED);

        assertThat(service.tryMarkProcessing(MISSING_ID, TASK_ID)).isFalse();
        assertThat(service.tryMarkProcessing(KB_ID, OTHER_TASK_ID)).isFalse();
        assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.QUEUED);
    }

    // ==================== resetForRetry ====================

    @ParameterizedTest
    @EnumSource(value = QuestionGenStatus.class, names = {"PROCESSING", "COMPLETED", "FAILED", "NONE"})
    @DisplayName("TC-17 tryMarkProcessing：非 QUEUED 状态返回 false 且不改状态")
    void tc17_tryMarkProcessingWrongStatus(QuestionGenStatus status) {
        kb.setQuestionGenStatus(status);

        assertThat(service.tryMarkProcessing(KB_ID, TASK_ID)).isFalse();
        assertThat(kb.getQuestionGenStatus()).isEqualTo(status);
    }

    @Test
    @DisplayName("TC-18 resetForRetry：PROCESSING + taskId 匹配时回退 QUEUED")
    void tc18_resetForRetryHappyPath() {
        kb.setQuestionGenStatus(QuestionGenStatus.PROCESSING);

        assertThat(service.resetForRetry(KB_ID, TASK_ID)).isTrue();
        assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.QUEUED);
        assertThat(kb.getQuestionGenUpdatedAt()).isNotNull();
    }

    @ParameterizedTest
    @EnumSource(value = QuestionGenStatus.class, names = {"QUEUED", "COMPLETED", "FAILED", "NONE"})
    @DisplayName("TC-19 resetForRetry：非 PROCESSING 状态返回 false")
    void tc19_resetForRetryWrongStatus(QuestionGenStatus status) {
        kb.setQuestionGenStatus(status);

        assertThat(service.resetForRetry(KB_ID, TASK_ID)).isFalse();
        assertThat(kb.getQuestionGenStatus()).isEqualTo(status);
    }

    // ==================== markFailed ====================

    @Test
    @DisplayName("TC-20 resetForRetry：知识库不存在或 taskId 不匹配返回 false")
    void tc20_resetForRetryGuards() {
        kb.setQuestionGenStatus(QuestionGenStatus.PROCESSING);

        assertThat(service.resetForRetry(MISSING_ID, TASK_ID)).isFalse();
        assertThat(service.resetForRetry(KB_ID, OTHER_TASK_ID)).isFalse();
        assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.PROCESSING);
    }

    @ParameterizedTest
    @EnumSource(value = QuestionGenStatus.class, names = {"NONE", "QUEUED", "PROCESSING", "FAILED"})
    @DisplayName("TC-21 markFailed：非终态置 FAILED 并写入安全失败文案")
    void tc21_markFailedHappyPath(QuestionGenStatus status) {
        kb.setQuestionGenStatus(status);

        assertThat(service.markFailed(KB_ID, TASK_ID)).isTrue();
        assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.FAILED);
        assertThat(kb.getQuestionGenError()).isEqualTo(QuestionGenStateService.SAFE_FAILURE_MESSAGE);
        assertThat(kb.getQuestionGenUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("TC-22 markFailed：COMPLETED 终态不被覆盖")
    void tc22_markFailedKeepsCompleted() {
        kb.setQuestionGenStatus(QuestionGenStatus.COMPLETED);
        kb.setQuestionGenError(null);

        assertThat(service.markFailed(KB_ID, TASK_ID)).isFalse();
        assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.COMPLETED);
        assertThat(kb.getQuestionGenError()).isNull();
    }

    // ==================== replaceQuestionsAndComplete ====================

    @Test
    @DisplayName("TC-23 markFailed：知识库不存在或 taskId 不匹配返回 false")
    void tc23_markFailedGuards() {
        kb.setQuestionGenStatus(QuestionGenStatus.PROCESSING);

        assertThat(service.markFailed(MISSING_ID, TASK_ID)).isFalse();
        assertThat(service.markFailed(KB_ID, OTHER_TASK_ID)).isFalse();
        assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.PROCESSING);
    }

    @Test
    @DisplayName("TC-24 replaceQuestionsAndComplete：替换题目并置 COMPLETED（无跳过）")
    void tc24_replaceQuestionsHappyPath() {
        kb.setQuestionGenStatus(QuestionGenStatus.PROCESSING);
        kb.setQuestionGenError("旧错误");
        List<KnowledgeBaseQuestionEntity> questions = List.of(new KnowledgeBaseQuestionEntity(),
                new KnowledgeBaseQuestionEntity());

        assertThat(service.replaceQuestionsAndComplete(KB_ID, TASK_ID, questions, 0)).isTrue();

        assertThat(questions).allSatisfy(question -> assertThat(question.getKnowledgeBase()).isSameAs(kb));
        verify(questionRepository).deleteByKnowledgeBaseId(KB_ID);
        verify(questionRepository).saveAll(questions);
        assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.COMPLETED);
        assertThat(kb.getQuestionGenError()).isNull();
        assertThat(kb.getQuestionGenMessage()).isEqualTo("已生成 2 道题");
        assertThat(kb.getQuestionGenSavedCount()).isEqualTo(2);
        assertThat(kb.getQuestionGenSkippedCount()).isZero();
        assertThat(kb.getQuestionGenUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("TC-25 replaceQuestionsAndComplete：存在跳过题目时消息带跳过数")
    void tc25_replaceQuestionsWithSkipped() {
        kb.setQuestionGenStatus(QuestionGenStatus.PROCESSING);

        assertThat(service.replaceQuestionsAndComplete(
                KB_ID, TASK_ID, List.of(new KnowledgeBaseQuestionEntity(), new KnowledgeBaseQuestionEntity()), 3))
                .isTrue();

        assertThat(kb.getQuestionGenMessage()).isEqualTo("已生成 2 道题，跳过 3 道重复题");
        assertThat(kb.getQuestionGenSavedCount()).isEqualTo(2);
        assertThat(kb.getQuestionGenSkippedCount()).isEqualTo(3);
    }

    @ParameterizedTest
    @EnumSource(value = QuestionGenStatus.class, names = {"QUEUED", "COMPLETED", "FAILED", "NONE"})
    @DisplayName("TC-26 replaceQuestionsAndComplete：非 PROCESSING 状态返回 false 且不落库")
    void tc26_replaceQuestionsWrongStatus(QuestionGenStatus status) {
        kb.setQuestionGenStatus(status);

        assertThat(service.replaceQuestionsAndComplete(
                KB_ID, TASK_ID, List.of(new KnowledgeBaseQuestionEntity()), 0)).isFalse();

        verify(questionRepository, never()).deleteByKnowledgeBaseId(anyLong());
        verify(questionRepository, never()).saveAll(any());
        assertThat(kb.getQuestionGenStatus()).isEqualTo(status);
    }

    // ==================== 恢复调度 ====================

    @Test
    @DisplayName("TC-27 replaceQuestionsAndComplete：知识库不存在或 taskId 不匹配返回 false 且不落库")
    void tc27_replaceQuestionsGuards() {
        kb.setQuestionGenStatus(QuestionGenStatus.PROCESSING);

        assertThat(service.replaceQuestionsAndComplete(
                MISSING_ID, TASK_ID, List.of(new KnowledgeBaseQuestionEntity()), 0)).isFalse();
        assertThat(service.replaceQuestionsAndComplete(
                KB_ID, OTHER_TASK_ID, List.of(new KnowledgeBaseQuestionEntity()), 0)).isFalse();

        verify(questionRepository, never()).deleteByKnowledgeBaseId(anyLong());
        verify(questionRepository, never()).saveAll(any());
        assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.PROCESSING);
    }

    @Test
    @DisplayName("TC-28 touchQueuedForRecovery：QUEUED 且超过阈值时推进时间")
    void tc28_touchQueuedStale() {
        kb.setQuestionGenStatus(QuestionGenStatus.QUEUED);
        kb.setQuestionGenUpdatedAt(LocalDateTime.now().minusMinutes(30));

        assertThat(service.touchQueuedForRecovery(KB_ID, TASK_ID, LocalDateTime.now().minusMinutes(10)))
                .isTrue();
        assertThat(kb.getQuestionGenUpdatedAt()).isAfter(LocalDateTime.now().minusMinutes(1));
        assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.QUEUED);
    }

    @Test
    @DisplayName("TC-29 touchQueuedForRecovery：更新时间为 null 视为过期")
    void tc29_touchQueuedNullUpdatedAt() {
        kb.setQuestionGenStatus(QuestionGenStatus.QUEUED);
        kb.setQuestionGenUpdatedAt(null);

        assertThat(service.touchQueuedForRecovery(KB_ID, TASK_ID, LocalDateTime.now())).isTrue();
        assertThat(kb.getQuestionGenUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("TC-30 touchQueuedForRecovery：未超过阈值返回 false 且不推进时间")
    void tc30_touchQueuedNotStale() {
        LocalDateTime updatedAt = LocalDateTime.now().minusMinutes(1);
        kb.setQuestionGenStatus(QuestionGenStatus.QUEUED);
        kb.setQuestionGenUpdatedAt(updatedAt);

        assertThat(service.touchQueuedForRecovery(KB_ID, TASK_ID, LocalDateTime.now().minusMinutes(10)))
                .isFalse();
        assertThat(kb.getQuestionGenUpdatedAt()).isEqualTo(updatedAt);
    }

    @ParameterizedTest
    @EnumSource(value = QuestionGenStatus.class, names = {"PROCESSING", "COMPLETED", "FAILED", "NONE"})
    @DisplayName("TC-31 touchQueuedForRecovery：非 QUEUED 状态返回 false")
    void tc31_touchQueuedWrongStatus(QuestionGenStatus status) {
        kb.setQuestionGenStatus(status);
        kb.setQuestionGenUpdatedAt(LocalDateTime.now().minusMinutes(30));

        assertThat(service.touchQueuedForRecovery(KB_ID, TASK_ID, LocalDateTime.now().minusMinutes(10)))
                .isFalse();
        assertThat(kb.getQuestionGenStatus()).isEqualTo(status);
    }

    @Test
    @DisplayName("TC-32 touchQueuedForRecovery：知识库不存在或 taskId 不匹配返回 false")
    void tc32_touchQueuedGuards() {
        kb.setQuestionGenStatus(QuestionGenStatus.QUEUED);
        kb.setQuestionGenUpdatedAt(LocalDateTime.now().minusMinutes(30));

        assertThat(service.touchQueuedForRecovery(MISSING_ID, TASK_ID, LocalDateTime.now())).isFalse();
        assertThat(service.touchQueuedForRecovery(KB_ID, OTHER_TASK_ID, LocalDateTime.now())).isFalse();
    }

    @Test
    @DisplayName("TC-33 resetStaleProcessing：PROCESSING 且超过阈值时回退 QUEUED")
    void tc33_resetStaleProcessingHappyPath() {
        kb.setQuestionGenStatus(QuestionGenStatus.PROCESSING);
        kb.setQuestionGenUpdatedAt(LocalDateTime.now().minusMinutes(30));

        assertThat(service.resetStaleProcessing(KB_ID, TASK_ID, LocalDateTime.now().minusMinutes(10)))
                .isTrue();
        assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.QUEUED);
        assertThat(kb.getQuestionGenUpdatedAt()).isAfter(LocalDateTime.now().minusMinutes(1));
    }

    @Test
    @DisplayName("TC-34 resetStaleProcessing：未超过阈值返回 false 且保持 PROCESSING")
    void tc34_resetStaleProcessingNotStale() {
        kb.setQuestionGenStatus(QuestionGenStatus.PROCESSING);
        kb.setQuestionGenUpdatedAt(LocalDateTime.now().minusMinutes(1));

        assertThat(service.resetStaleProcessing(KB_ID, TASK_ID, LocalDateTime.now().minusMinutes(10)))
                .isFalse();
        assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.PROCESSING);
    }

    @ParameterizedTest
    @EnumSource(value = QuestionGenStatus.class, names = {"QUEUED", "COMPLETED", "FAILED", "NONE"})
    @DisplayName("TC-35 resetStaleProcessing：非 PROCESSING 状态返回 false")
    void tc35_resetStaleProcessingWrongStatus(QuestionGenStatus status) {
        kb.setQuestionGenStatus(status);
        kb.setQuestionGenUpdatedAt(LocalDateTime.now().minusMinutes(30));

        assertThat(service.resetStaleProcessing(KB_ID, TASK_ID, LocalDateTime.now().minusMinutes(10)))
                .isFalse();
        assertThat(kb.getQuestionGenStatus()).isEqualTo(status);
    }

    // ==================== 辅助方法 ====================

    @Test
    @DisplayName("TC-36 resetStaleProcessing：知识库不存在或 taskId 不匹配返回 false")
    void tc36_resetStaleProcessingGuards() {
        kb.setQuestionGenStatus(QuestionGenStatus.PROCESSING);
        kb.setQuestionGenUpdatedAt(LocalDateTime.now().minusMinutes(30));

        assertThat(service.resetStaleProcessing(MISSING_ID, TASK_ID, LocalDateTime.now())).isFalse();
        assertThat(service.resetStaleProcessing(KB_ID, OTHER_TASK_ID, LocalDateTime.now())).isFalse();
        assertThat(kb.getQuestionGenStatus()).isEqualTo(QuestionGenStatus.PROCESSING);
    }
}
