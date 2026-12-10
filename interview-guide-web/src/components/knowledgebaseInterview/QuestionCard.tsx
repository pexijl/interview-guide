import {useState} from 'react';
import {AlertTriangle, Archive, Check, ChevronDown, Copy, Pencil, Trash2,} from 'lucide-react';
import type {KnowledgeBaseQuestion, KnowledgeBaseQuestionStatus,} from '../../api/knowledgebase';
import {getDifficultyLabel, getStatusLabel,} from '../../constants/knowledgebaseInterview';
import {getFollowUpQualityWarning} from './interviewCapacity';
import {Badge} from '../ui';

interface QuestionCardProps {
    question: KnowledgeBaseQuestion;
    selected?: boolean;
    targetFollowUpCount?: number | null;
    onSelect?: (id: number) => void;
    onEdit: (question: KnowledgeBaseQuestion) => void;
    onUpdateStatus: (questionId: number, status: KnowledgeBaseQuestionStatus) => void;
    onDelete: (question: KnowledgeBaseQuestion) => void;
}

const STATUS_BADGE_VARIANT: Record<
    KnowledgeBaseQuestionStatus,
    'success' | 'warning' | 'neutral' | 'danger'
> = {
    ACTIVE: 'success',
    DRAFT: 'warning',
    ARCHIVED: 'neutral',
    STALE: 'danger',
};

const STATUS_DOT_CLASS: Record<KnowledgeBaseQuestionStatus, string> = {
    ACTIVE: 'bg-(--success)',
    DRAFT: 'bg-(--warning)',
    ARCHIVED: 'bg-(--text-disabled)',
    STALE: 'bg-(--danger)',
};

export default function QuestionCard({
                                         question,
                                         selected = false,
                                         targetFollowUpCount,
                                         onSelect,
                                         onEdit,
                                         onUpdateStatus,
                                         onDelete,
                                     }: QuestionCardProps) {
    const [expanded, setExpanded] = useState(false);
    const [copiedAnswer, setCopiedAnswer] = useState(false);

    const usableFollowUpCount = question.followUps.filter((followUp) =>
        followUp.question?.trim()
    ).length;
    const followUpQualityWarning = getFollowUpQualityWarning(
        usableFollowUpCount,
        targetFollowUpCount
    );
    const hasDetail = Boolean(
        question.referenceAnswer
        || question.keyPoints.length > 0
        || question.scoringRubric
        || question.followUps.length > 0
    );

    const handleCopyAnswer = async () => {
        if (!question.referenceAnswer) return;
        try {
            await navigator.clipboard.writeText(question.referenceAnswer);
            setCopiedAnswer(true);
            window.setTimeout(() => setCopiedAnswer(false), 1800);
        } catch {
            // ignore clipboard failure
        }
    };

    return (
        <div
            className={`rounded-(--radius-lg) border p-4 sm:p-5 transition-all ${
                selected
                    ? 'border-(--text) bg-(--surface-sunken)'
                    : 'border-(--border) bg-(--surface) hover:border-(--border-color-strong)'
            }`}
        >
            <div className="flex items-start gap-3">
                {onSelect && (
                    <input
                        type="checkbox"
                        checked={selected}
                        onChange={() => onSelect(question.id)}
                        aria-label={`选择题目：${question.question}`}
                        className="mt-1 w-4 h-4 rounded border-(--border) accent-(--primary) shrink-0 cursor-pointer"
                    />
                )}

                <div className="min-w-0 flex-1">
                    {/* 标签行 */}
                    <div className="flex flex-wrap items-center gap-1.5 mb-2">
                        <Badge variant={STATUS_BADGE_VARIANT[question.status] ?? 'neutral'}>
                            <span
                                className={`w-1.5 h-1.5 rounded-full ${STATUS_DOT_CLASS[question.status] ?? 'bg-(--text-disabled)'}`}
                            />
                            {getStatusLabel(question.status)}
                        </Badge>
                        {question.category && (
                            <Badge variant="neutral">{question.category}</Badge>
                        )}
                        <Badge variant="neutral">{getDifficultyLabel(question.difficulty)}</Badge>
                        <span
                            className="inline-flex items-center px-2 py-0.5 rounded-full text-[11px] font-mono tabular-nums bg-(--surface-sunken) text-(--text-muted) border border-(--border)">
                            {usableFollowUpCount} 追问
                        </span>
                        {followUpQualityWarning && (
                            <Badge variant="warning">
                                <AlertTriangle className="w-3 h-3"/>
                                {followUpQualityWarning}
                            </Badge>
                        )}
                    </div>

                    {/* 题干 */}
                    <button
                        type="button"
                        onClick={() => hasDetail && setExpanded((prev) => !prev)}
                        className={`block w-full text-left ${hasDetail ? 'cursor-pointer' : 'cursor-default'}`}
                    >
                        <h3 className="text-sm sm:text-base font-semibold text-(--text) leading-relaxed">
                            {question.question}
                        </h3>
                    </button>

                    {/* 折叠态参考答案摘要 */}
                    {!expanded && question.referenceAnswer && (
                        <p className="mt-2 text-xs sm:text-sm text-(--text-subtle) line-clamp-2 leading-relaxed">
                            {question.referenceAnswer}
                        </p>
                    )}

                    {/* 展开切换 */}
                    {hasDetail && (
                        <button
                            type="button"
                            onClick={() => setExpanded((prev) => !prev)}
                            className="mt-2.5 inline-flex items-center gap-1 text-xs font-medium text-(--text-subtle) hover:text-(--text) transition-colors cursor-pointer"
                        >
                            <ChevronDown
                                className={`w-3.5 h-3.5 transition-transform ${expanded ? 'rotate-180' : ''}`}
                            />
                            {expanded ? '收起详情' : '查看参考答案、评分要点与追问'}
                        </button>
                    )}

                    {/* 展开详情 */}
                    {expanded && (
                        <div className="mt-3.5 space-y-3.5 border-t border-(--border) pt-3.5">
                            {question.topicSummary && (
                                <DetailSection title="主题摘要" body={question.topicSummary}/>
                            )}

                            {question.referenceAnswer && (
                                <div className="space-y-1.5">
                                    <div className="flex items-center justify-between gap-2">
                                        <p className="text-xs font-semibold text-(--text-muted)">参考答案</p>
                                        <button
                                            type="button"
                                            onClick={() => void handleCopyAnswer()}
                                            className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-medium bg-(--surface-sunken) text-(--text-subtle) hover:text-(--text) transition-colors cursor-pointer"
                                        >
                                            {copiedAnswer ? (
                                                <>
                                                    <Check className="w-3 h-3 text-(--success)"/>
                                                    已复制
                                                </>
                                            ) : (
                                                <>
                                                    <Copy className="w-3 h-3"/>
                                                    复制答案
                                                </>
                                            )}
                                        </button>
                                    </div>
                                    <div
                                        className="rounded-xl bg-(--surface-sunken) border border-(--border) p-3 text-xs sm:text-sm text-(--text) whitespace-pre-line leading-relaxed">
                                        {question.referenceAnswer}
                                    </div>
                                </div>
                            )}

                            {question.keyPoints.length > 0 && (
                                <div className="space-y-1.5">
                                    <p className="text-xs font-semibold text-(--text-muted)">评分要点</p>
                                    <div className="flex flex-wrap gap-1.5">
                                        {question.keyPoints.map((point, idx) => (
                                            <span
                                                key={idx}
                                                className="inline-flex items-center px-2.5 py-1 rounded-lg bg-(--surface-sunken) border border-(--border) text-xs text-(--text-subtle)"
                                            >
                                                {point}
                                            </span>
                                        ))}
                                    </div>
                                </div>
                            )}

                            {question.scoringRubric && (
                                <DetailSection title="评分规则" body={question.scoringRubric}/>
                            )}

                            {question.followUps.length > 0 && (
                                <div className="space-y-2">
                                    <p className="text-xs font-semibold text-(--text-muted)">
                                        深度追问（{question.followUps.length}）
                                    </p>
                                    <div className="space-y-2">
                                        {question.followUps.map((followUp, idx) => (
                                            <div
                                                key={idx}
                                                className="rounded-xl bg-(--surface-sunken) border border-(--border) px-3.5 py-2.5 space-y-1"
                                            >
                                                <p className="text-xs sm:text-sm font-medium text-(--text)">
                                                    <span className="font-mono text-(--text-muted) mr-1.5">
                                                        Q{idx + 1}.
                                                    </span>
                                                    {followUp.question}
                                                </p>
                                                {followUp.referenceAnswer && (
                                                    <p className="text-xs text-(--text-subtle) whitespace-pre-line leading-relaxed">
                                                        参考答案：{followUp.referenceAnswer}
                                                    </p>
                                                )}
                                                {followUp.keyPoints && followUp.keyPoints.length > 0 && (
                                                    <p className="text-[11px] text-(--text-muted)">
                                                        要点：{followUp.keyPoints.join('、')}
                                                    </p>
                                                )}
                                            </div>
                                        ))}
                                    </div>
                                </div>
                            )}
                        </div>
                    )}
                </div>

                {/* 右侧操作图标组 */}
                <div className="flex items-center gap-0.5 shrink-0">
                    <button
                        type="button"
                        onClick={() => onEdit(question)}
                        aria-label="编辑题目"
                        title="编辑"
                        className="p-2 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                    >
                        <Pencil className="w-4 h-4"/>
                    </button>
                    {question.status !== 'ACTIVE' && (
                        <button
                            type="button"
                            onClick={() => onUpdateStatus(question.id, 'ACTIVE')}
                            aria-label="启用题目"
                            title="启用（用于专项面试）"
                            className="p-2 rounded-full text-(--text-muted) hover:text-(--success) hover:bg-(--success-soft) transition-colors cursor-pointer"
                        >
                            <Check className="w-4 h-4"/>
                        </button>
                    )}
                    {question.status !== 'ARCHIVED' && (
                        <button
                            type="button"
                            onClick={() => onUpdateStatus(question.id, 'ARCHIVED')}
                            aria-label="归档题目"
                            title="归档"
                            className="p-2 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                        >
                            <Archive className="w-4 h-4"/>
                        </button>
                    )}
                    <button
                        type="button"
                        onClick={() => onDelete(question)}
                        aria-label="删除题目"
                        title="删除"
                        className="p-2 rounded-full text-(--text-muted) hover:text-(--danger) hover:bg-(--danger-soft) transition-colors cursor-pointer"
                    >
                        <Trash2 className="w-4 h-4"/>
                    </button>
                </div>
            </div>
        </div>
    );
}

function DetailSection({title, body}: { title: string; body: string }) {
    return (
        <div className="space-y-1">
            <p className="text-xs font-semibold text-(--text-muted)">{title}</p>
            <p className="text-xs sm:text-sm text-(--text-subtle) whitespace-pre-line leading-relaxed">
                {body}
            </p>
        </div>
    );
}
