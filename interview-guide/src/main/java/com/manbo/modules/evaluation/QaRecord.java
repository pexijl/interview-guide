package com.manbo.modules.evaluation;

import java.util.List;

/**
 * 通用面试问答记录（文字面试和语音面试共用）
 * questionIndex 与 parentQuestionIndex 均为 0-based，展示时再加 1
 */
public record QaRecord(
        int questionIndex,
        String question,
        String category,
        String userAnswer,   // null 表示未回答
        boolean followUp,
        Integer parentQuestionIndex,
        String referenceAnswer,
        List<String> keyPoints,
        String scoringRubric
) {
    public QaRecord(int questionIndex, String question, String category, String userAnswer) {
        this(questionIndex, question, category, userAnswer, false, null, null, List.of(), null);
    }

    public QaRecord(int questionIndex, String question, String category, String userAnswer,
                    boolean followUp, Integer parentQuestionIndex) {
        this(questionIndex, question, category, userAnswer, followUp, parentQuestionIndex, null, List.of(), null);
    }

    public boolean hasOwnReference() {
        return hasOwnReferenceAnswer()
                || (scoringRubric != null && !scoringRubric.isBlank())
                || (keyPoints != null && !keyPoints.isEmpty());
    }

    public boolean hasOwnReferenceAnswer() {
        return referenceAnswer != null && !referenceAnswer.isBlank();
    }

    /**
     * 追问所属的主问题索引；非追问返回自身索引
     */
    public int groupRootIndex() {
        return followUp && parentQuestionIndex != null ? parentQuestionIndex : questionIndex;
    }
}
