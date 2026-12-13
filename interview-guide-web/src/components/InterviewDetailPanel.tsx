import {useMemo, useState} from 'react';
import {AnimatePresence, motion} from 'framer-motion';
import {
    AlertTriangle,
    BookOpen,
    Check,
    CheckCircle2,
    ChevronDown,
    Copy,
    MessageSquare,
    Sparkles,
    Target,
} from 'lucide-react';
import type {AnswerItem, InterviewDetail} from '../api/history';
import {filterAnswersForReview, type QuestionReviewFilter, summarizeAnswerReview,} from '../pages/interviewReview';
import {getScoreColor, getScoreProgressColor, getScoreTextColor, getScoreTierLabel, getScoreVar,} from '../utils/score';
import {Badge, Card} from './ui';

interface InterviewDetailPanelProps {
    interview: InterviewDetail;
}

export default function InterviewDetailPanel({interview}: InterviewDetailPanelProps) {
    const answers = useMemo(() => interview.answers ?? [], [interview.answers]);
    const [questionFilter, setQuestionFilter] = useState<QuestionReviewFilter>('all');
    const [expandedQuestions, setExpandedQuestions] = useState<Set<number>>(() => {
        const set = new Set<number>();
        answers.forEach((_, idx) => set.add(idx));
        return set;
    });

    const answerSummary = useMemo(() => summarizeAnswerReview(answers), [answers]);
    const visibleAnswers = useMemo(
        () => filterAnswersForReview(answers, questionFilter),
        [answers, questionFilter]
    );

    const toggleQuestion = (questionIndex: number) => {
        setExpandedQuestions((prev) => {
            const next = new Set(prev);
            if (next.has(questionIndex)) next.delete(questionIndex);
            else next.add(questionIndex);
            return next;
        });
    };

    const allVisibleExpanded =
        visibleAnswers.length > 0
        && visibleAnswers.every((a) => expandedQuestions.has(a.questionIndex));

    const toggleAllVisible = () => {
        if (allVisibleExpanded) {
            setExpandedQuestions(new Set());
        } else {
            setExpandedQuestions(new Set(visibleAnswers.map((a) => a.questionIndex)));
        }
    };

    const score = typeof interview.overallScore === 'number'
        ? Math.max(0, Math.min(100, interview.overallScore))
        : null;
    const radius = 44;
    const circumference = 2 * Math.PI * radius;
    const strokeDashoffset =
        score !== null ? circumference - (score / 100) * circumference : circumference;

    return (
        <div className="space-y-6">
            {/* ==================== 1. 综合复盘得分仪表盘 ==================== */}
            <Card className="space-y-5">
                <div className="flex flex-col md:flex-row md:items-center gap-6">
                    {/* 左侧圆环得分 */}
                    <div className="flex items-center gap-5 shrink-0">
                        <div className="relative w-28 h-28 shrink-0">
                            <svg className="w-28 h-28 -rotate-90" viewBox="0 0 104 104" aria-hidden="true">
                                <circle
                                    cx="52"
                                    cy="52"
                                    r={radius}
                                    fill="none"
                                    stroke="var(--border)"
                                    strokeWidth="7"
                                />
                                {score !== null && (
                                    <circle
                                        cx="52"
                                        cy="52"
                                        r={radius}
                                        fill="none"
                                        stroke={getScoreVar(score)}
                                        strokeWidth="7"
                                        strokeLinecap="round"
                                        strokeDasharray={circumference}
                                        strokeDashoffset={strokeDashoffset}
                                        className="transition-all duration-700 ease-out"
                                    />
                                )}
                            </svg>
                            <div className="absolute inset-0 flex flex-col items-center justify-center">
                                <span
                                    className={`text-3xl font-bold font-mono tabular-nums leading-none ${
                                        score !== null ? getScoreTextColor(score) : 'text-(--text)'
                                    }`}
                                >
                                    {score ?? '—'}
                                </span>
                                <span className="text-[11px] font-mono text-(--text-muted) mt-1">
                                    / 100
                                </span>
                            </div>
                        </div>

                        <div className="space-y-2">
                            <div className="flex flex-wrap items-center gap-2">
                                <Badge variant="ai">
                                    <Sparkles className="w-3 h-3"/>
                                    <span>AI 复盘总评</span>
                                </Badge>
                                {score !== null && (
                                    <span
                                        className={`px-2.5 py-0.5 rounded-full text-xs font-semibold ${getScoreColor(
                                            score
                                        )}`}
                                    >
                                        {getScoreTierLabel(score)}
                                    </span>
                                )}
                            </div>
                            <div className="flex flex-wrap items-center gap-3 text-xs text-(--text-muted) font-mono">
                                <span>共 {answerSummary.total || interview.totalQuestions || 0} 题</span>
                                {answerSummary.averageQuestionScore !== null && (
                                    <>
                                        <span>·</span>
                                        <span>题均 {answerSummary.averageQuestionScore} 分</span>
                                    </>
                                )}
                                {answerSummary.weakCount > 0 && (
                                    <>
                                        <span>·</span>
                                        <span className="text-(--warning)">
                                            薄弱题 {answerSummary.weakCount} 道
                                        </span>
                                    </>
                                )}
                            </div>
                        </div>
                    </div>

                    {/* 右侧综合评语 */}
                    <div
                        className="flex-1 rounded-2xl p-4 sm:p-5 border border-(--border) text-sm text-(--text) leading-relaxed"
                        style={{background: 'var(--gradient-ai-subtle)'}}
                    >
                        {interview.overallFeedback || '本次模拟面试已完成评估，请结合下方逐题点评与参考答案针对性查漏补缺。'}
                    </div>
                </div>
            </Card>

            {/* ==================== 2. 优势亮点 & 重点改进双栏 ==================== */}
            {((interview.strengths && interview.strengths.length > 0)
                || (interview.improvements && interview.improvements.length > 0)) && (
                <div className="grid grid-cols-1 md:grid-cols-2 gap-5">
                    {interview.strengths && interview.strengths.length > 0 && (
                        <Card className="space-y-3.5">
                            <div className="flex items-center gap-2">
                                <span
                                    className="w-7 h-7 rounded-lg bg-(--success-soft) text-(--success) inline-flex items-center justify-center">
                                    <CheckCircle2 className="w-4 h-4"/>
                                </span>
                                <h3 className="text-sm font-semibold text-(--text)">表现优势</h3>
                            </div>
                            <ul className="space-y-2.5">
                                {interview.strengths.map((item, idx) => (
                                    <li
                                        key={idx}
                                        className="flex items-start gap-2.5 text-sm text-(--text-subtle) leading-relaxed"
                                    >
                                        <span className="w-1.5 h-1.5 rounded-full bg-(--success) mt-2 shrink-0"/>
                                        <span>{item}</span>
                                    </li>
                                ))}
                            </ul>
                        </Card>
                    )}

                    {interview.improvements && interview.improvements.length > 0 && (
                        <Card className="space-y-3.5">
                            <div className="flex items-center gap-2">
                                <span
                                    className="w-7 h-7 rounded-lg bg-(--warning-soft) text-(--warning) inline-flex items-center justify-center">
                                    <Target className="w-4 h-4"/>
                                </span>
                                <h3 className="text-sm font-semibold text-(--text)">重点改进建议</h3>
                            </div>
                            <ul className="space-y-2.5">
                                {interview.improvements.map((item, idx) => (
                                    <li
                                        key={idx}
                                        className="flex items-start gap-2.5 text-sm text-(--text-subtle) leading-relaxed"
                                    >
                                        <span className="w-1.5 h-1.5 rounded-full bg-(--warning) mt-2 shrink-0"/>
                                        <span>{item}</span>
                                    </li>
                                ))}
                            </ul>
                        </Card>
                    )}
                </div>
            )}

            {/* ==================== 3. 逐题深度复盘区 ==================== */}
            <section className="space-y-4">
                <div className="flex flex-wrap items-center justify-between gap-3">
                    <div className="flex flex-wrap items-center gap-3">
                        <h3 className="text-base font-bold text-(--text)">逐题深度复盘</h3>

                        {answers.length > 0 && (
                            <div
                                role="tablist"
                                aria-label="按单题得分筛选"
                                className="inline-flex items-center gap-1 p-1 rounded-full bg-(--surface) border border-(--border)"
                            >
                                {(
                                    [
                                        {id: 'all', label: '全部', count: answerSummary.total},
                                        {id: 'weak', label: '薄弱题 <70', count: answerSummary.weakCount},
                                        {id: 'strong', label: '亮点题 ≥85', count: answerSummary.strongCount},
                                    ] as const
                                ).map((tab) => {
                                    if (tab.id !== 'all' && tab.count === 0) return null;
                                    const active = questionFilter === tab.id;
                                    return (
                                        <button
                                            key={tab.id}
                                            type="button"
                                            role="tab"
                                            aria-selected={active}
                                            onClick={() => setQuestionFilter(tab.id)}
                                            className={[
                                                'px-2.5 py-1 rounded-full text-xs font-medium transition-colors cursor-pointer',
                                                active
                                                    ? 'bg-(--primary) text-(--on-primary)'
                                                    : 'text-(--text-muted) hover:text-(--text)',
                                            ].join(' ')}
                                        >
                                            {tab.label} ({tab.count})
                                        </button>
                                    );
                                })}
                            </div>
                        )}
                    </div>

                    {visibleAnswers.length > 0 && (
                        <button
                            type="button"
                            onClick={toggleAllVisible}
                            className="text-xs font-medium text-(--text-subtle) hover:text-(--text) transition-colors cursor-pointer"
                        >
                            {allVisibleExpanded ? '全部收起' : '全部展开'}
                        </button>
                    )}
                </div>

                {visibleAnswers.length === 0 ? (
                    <Card className="py-12 text-center text-sm text-(--text-muted)">
                        {answers.length === 0
                            ? '暂无逐题作答详情'
                            : '当前筛选条件下没有对应题目'}
                    </Card>
                ) : (
                    <div className="space-y-3.5">
                        {visibleAnswers.map((answer) => (
                            <QuestionReviewCard
                                key={answer.questionIndex}
                                answer={answer}
                                isExpanded={expandedQuestions.has(answer.questionIndex)}
                                onToggle={() => toggleQuestion(answer.questionIndex)}
                            />
                        ))}
                    </div>
                )}
            </section>
        </div>
    );
}

function QuestionReviewCard({
                                answer,
                                isExpanded,
                                onToggle,
                            }: {
    answer: AnswerItem;
    isExpanded: boolean;
    onToggle: () => void;
}) {
    const [copiedRef, setCopiedRef] = useState(false);
    const score = typeof answer.score === 'number' ? answer.score : 0;
    const isMissingAnswer =
        !answer.userAnswer || answer.userAnswer.trim() === '' || answer.userAnswer.trim() === '不知道';

    const handleCopyRef = async (e: React.MouseEvent) => {
        e.stopPropagation();
        if (!answer.referenceAnswer) return;
        try {
            await navigator.clipboard.writeText(answer.referenceAnswer);
            setCopiedRef(true);
            window.setTimeout(() => setCopiedRef(false), 1800);
        } catch {
            // 忽略剪贴板受限环境
        }
    };

    return (
        <div className="rounded-[20px] border border-(--border) bg-(--surface) shadow-(--shadow-xs) overflow-hidden">
            {/* 头部点击折叠区 */}
            <button
                type="button"
                onClick={onToggle}
                aria-expanded={isExpanded}
                className="w-full px-5 py-4 text-left hover:bg-(--surface-sunken)/45 transition-colors cursor-pointer space-y-2.5"
            >
                <div className="flex flex-wrap items-center justify-between gap-3">
                    <div className="flex flex-wrap items-center gap-2">
                        <span
                            className="w-7 h-7 rounded-lg bg-(--surface-sunken) border border-(--border) font-mono text-xs font-bold text-(--text) inline-flex items-center justify-center">
                            Q{answer.questionIndex + 1}
                        </span>
                        <Badge variant="neutral">{answer.category || '综合考察'}</Badge>
                        {score < 70 && (
                            <Badge variant="warning">
                                <AlertTriangle className="w-3 h-3"/>
                                <span>建议重点复盘</span>
                            </Badge>
                        )}
                    </div>

                    <div className="flex items-center gap-3 shrink-0">
                        <div className="hidden sm:flex items-center gap-2">
                            <div className="w-16 h-1.5 rounded-full bg-(--border) overflow-hidden">
                                <div
                                    className={`h-full rounded-full ${getScoreProgressColor(score)}`}
                                    style={{width: `${Math.min(100, Math.max(0, score))}%`}}
                                />
                            </div>
                        </div>
                        <span
                            className={`text-sm font-mono font-bold tabular-nums ${getScoreTextColor(score)}`}
                        >
                            {score} 分
                        </span>
                        <ChevronDown
                            className={`w-4 h-4 text-(--text-muted) transition-transform duration-200 ${
                                isExpanded ? 'rotate-180' : ''
                            }`}
                        />
                    </div>
                </div>

                <p className="text-sm sm:text-[15px] font-semibold text-(--text) leading-relaxed">
                    {answer.question}
                </p>
            </button>

            {/* 展开详情 */}
            <AnimatePresence initial={false}>
                {isExpanded && (
                    <motion.div
                        initial={{height: 0, opacity: 0}}
                        animate={{height: 'auto', opacity: 1}}
                        exit={{height: 0, opacity: 0}}
                        transition={{duration: 0.22}}
                        className="overflow-hidden border-t border-(--border-color-subtle)"
                    >
                        <div className="p-5 space-y-4">
                            {/* 1. 我的作答 */}
                            <div
                                className={[
                                    'rounded-2xl p-4 border space-y-1.5',
                                    isMissingAnswer
                                        ? 'bg-(--danger-soft) border-(--danger)/25'
                                        : 'bg-(--surface-sunken)/60 border-(--border)',
                                ].join(' ')}
                            >
                                <div className="flex items-center gap-1.5 text-xs font-medium text-(--text-muted)">
                                    <MessageSquare className="w-3.5 h-3.5"/>
                                    <span>我的作答</span>
                                </div>
                                <p
                                    className={`text-sm leading-relaxed whitespace-pre-wrap ${
                                        isMissingAnswer ? 'text-(--danger) font-medium' : 'text-(--text)'
                                    }`}
                                >
                                    {answer.userAnswer || '（本题未作答）'}
                                </p>
                            </div>

                            {/* 2. AI 逐题点评 */}
                            {answer.feedback && (
                                <div
                                    className="rounded-2xl p-4 border border-(--border) space-y-1.5"
                                    style={{background: 'var(--gradient-ai-subtle)'}}
                                >
                                    <div className="flex items-center gap-1.5 text-xs font-semibold text-(--text)">
                                        <Sparkles className="w-3.5 h-3.5"/>
                                        <span>AI 深度点评</span>
                                    </div>
                                    <p className="text-sm text-(--text-subtle) leading-relaxed">
                                        {answer.feedback}
                                    </p>
                                </div>
                            )}

                            {/* 3. 核心得分要点 */}
                            {answer.keyPoints && answer.keyPoints.length > 0 && (
                                <div className="space-y-2">
                                    <div className="text-xs font-medium text-(--text-muted)">
                                        核心得分要点
                                    </div>
                                    <div className="flex flex-wrap gap-1.5">
                                        {answer.keyPoints.map((point, idx) => (
                                            <Badge key={idx} variant="neutral">
                                                {point}
                                            </Badge>
                                        ))}
                                    </div>
                                </div>
                            )}

                            {/* 4. 参考答案 */}
                            {answer.referenceAnswer && (
                                <div
                                    className="rounded-2xl p-4 bg-(--surface-sunken)/50 border border-(--border) space-y-2">
                                    <div className="flex items-center justify-between gap-2">
                                        <div className="flex items-center gap-1.5 text-xs font-semibold text-(--text)">
                                            <BookOpen className="w-3.5 h-3.5 text-(--text-muted)"/>
                                            <span>参考答案</span>
                                        </div>
                                        <button
                                            type="button"
                                            onClick={(e) => void handleCopyRef(e)}
                                            className="inline-flex items-center gap-1 text-xs text-(--text-muted) hover:text-(--text) transition-colors cursor-pointer"
                                        >
                                            {copiedRef ? (
                                                <>
                                                    <Check className="w-3.5 h-3.5 text-(--success)"/>
                                                    <span>已复制</span>
                                                </>
                                            ) : (
                                                <>
                                                    <Copy className="w-3.5 h-3.5"/>
                                                    <span>复制</span>
                                                </>
                                            )}
                                        </button>
                                    </div>
                                    <div className="text-sm text-(--text-subtle) leading-relaxed whitespace-pre-line">
                                        {answer.referenceAnswer}
                                    </div>
                                </div>
                            )}
                        </div>
                    </motion.div>
                )}
            </AnimatePresence>
        </div>
    );
}
