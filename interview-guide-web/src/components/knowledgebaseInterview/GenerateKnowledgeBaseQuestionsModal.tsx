import {useEffect, useState} from 'react';
import {AlertCircle, Sparkles} from 'lucide-react';
import {
    CATEGORY_LIMIT_OPTIONS,
    DEFAULT_CATEGORY_LIMIT,
    DEFAULT_DIFFICULTY,
    DIFFICULTY_OPTIONS,
    FOLLOW_UP_COUNT_OPTIONS,
    GENERATE_COUNT_OPTIONS,
} from '../../constants/knowledgebaseInterview';
import {AiProviderSelect} from '../AiProviderSelect';
import {Button, Modal} from '../ui';

export interface GenerateQuestionsConfig {
    difficulty: string;
    questionCount: number;
    followUpCount: number;
    categoryLimit: number;
    aiProvider?: string;
}

interface GenerateKnowledgeBaseQuestionsModalProps {
    open: boolean;
    knowledgeBaseName: string;
    defaultDifficulty?: string;
    defaultCategoryLimit?: number;
    initialConfig?: GenerateQuestionsConfig | null;
    submitting: boolean;
    error: string;
    onClose: () => void;
    onSubmit: (config: GenerateQuestionsConfig) => void;
}

export default function GenerateKnowledgeBaseQuestionsModal({
                                                                open,
                                                                knowledgeBaseName,
                                                                defaultDifficulty = DEFAULT_DIFFICULTY,
                                                                defaultCategoryLimit = DEFAULT_CATEGORY_LIMIT,
                                                                initialConfig,
                                                                submitting,
                                                                error,
                                                                onClose,
                                                                onSubmit,
                                                            }: GenerateKnowledgeBaseQuestionsModalProps) {
    const [aiProvider, setAiProvider] = useState('');
    const [difficulty, setDifficulty] = useState(defaultDifficulty);
    const [questionCount, setQuestionCount] = useState(5);
    const [followUpCount, setFollowUpCount] = useState(2);
    const [categoryLimit, setCategoryLimit] = useState(defaultCategoryLimit);

    useEffect(() => {
        if (open) {
            setAiProvider(initialConfig?.aiProvider || '');
            setDifficulty(initialConfig?.difficulty || defaultDifficulty);
            setQuestionCount(initialConfig?.questionCount || 5);
            setFollowUpCount(initialConfig?.followUpCount ?? 2);
            setCategoryLimit(initialConfig?.categoryLimit || defaultCategoryLimit);
        }
    }, [open, defaultDifficulty, defaultCategoryLimit, initialConfig]);

    return (
        <Modal
            open={open}
            onClose={() => {
                if (!submitting) onClose();
            }}
            title="AI 生成专项题目"
            description={`基于「${knowledgeBaseName}」的向量切片自动提炼高频考点与参考答案`}
            maxWidthClassName="max-w-lg"
            closeOnBackdrop={!submitting}
            footer={
                <>
                    <Button variant="ghost" onClick={onClose} disabled={submitting}>
                        取消
                    </Button>
                    <Button
                        variant="ai"
                        loading={submitting}
                        disabled={submitting}
                        onClick={() =>
                            onSubmit({
                                difficulty,
                                questionCount,
                                followUpCount,
                                categoryLimit,
                                aiProvider: aiProvider || undefined,
                            })
                        }
                    >
                        {!submitting && <Sparkles className="w-4 h-4"/>}
                        {submitting ? '提交出题任务...' : '开始 AI 生成'}
                    </Button>
                </>
            }
        >
            <div className="space-y-4">
                <div
                    className="p-3.5 rounded-xl bg-(--surface-sunken) border border-(--border) text-xs text-(--text-subtle) leading-relaxed">
                    生成的题目默认进入「草稿」状态，面试方向将由模型基于文档正文自动归类并优先复用已有方向，审核启用后即可用于专项面试。
                </div>

                {/* 目标难度 */}
                <div className="space-y-1.5">
                    <span className="text-xs font-semibold text-(--text-subtle)">题目难度</span>
                    <div className="grid grid-cols-3 gap-2">
                        {DIFFICULTY_OPTIONS.map((option) => {
                            const active = difficulty === option.value;
                            return (
                                <button
                                    key={option.value}
                                    type="button"
                                    onClick={() => setDifficulty(option.value)}
                                    className={`py-2 rounded-xl text-xs font-semibold border transition-colors cursor-pointer ${
                                        active
                                            ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                            : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text) hover:bg-(--surface-sunken)'
                                    }`}
                                >
                                    {option.label}
                                </button>
                            );
                        })}
                    </div>
                </div>

                {/* 生成题量 */}
                <div className="space-y-1.5">
                    <span className="text-xs font-semibold text-(--text-subtle)">本次生成题量</span>
                    <div className="grid grid-cols-4 gap-2">
                        {GENERATE_COUNT_OPTIONS.map((count) => {
                            const active = questionCount === count;
                            return (
                                <button
                                    key={count}
                                    type="button"
                                    onClick={() => setQuestionCount(count)}
                                    className={`py-2 rounded-xl font-mono text-xs font-semibold tabular-nums border transition-colors cursor-pointer ${
                                        active
                                            ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                            : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text) hover:bg-(--surface-sunken)'
                                    }`}
                                >
                                    {count} 题
                                </button>
                            );
                        })}
                    </div>
                </div>

                {/* 方向上限 + 每题追问数 */}
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3.5">
                    <div className="space-y-1.5">
                        <span className="text-xs font-semibold text-(--text-subtle)">方向归类上限</span>
                        <div className="grid grid-cols-4 gap-1.5">
                            {CATEGORY_LIMIT_OPTIONS.map((count) => {
                                const active = categoryLimit === count;
                                return (
                                    <button
                                        key={count}
                                        type="button"
                                        onClick={() => setCategoryLimit(count)}
                                        className={`py-2 rounded-xl font-mono text-xs font-semibold tabular-nums border transition-colors cursor-pointer ${
                                            active
                                                ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                                : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text) hover:bg-(--surface-sunken)'
                                        }`}
                                    >
                                        {count} 个
                                    </button>
                                );
                            })}
                        </div>
                    </div>

                    <div className="space-y-1.5">
                        <span className="text-xs font-semibold text-(--text-subtle)">每题配套追问</span>
                        <div className="grid grid-cols-4 gap-1.5">
                            {FOLLOW_UP_COUNT_OPTIONS.map((count) => {
                                const active = followUpCount === count;
                                return (
                                    <button
                                        key={count}
                                        type="button"
                                        onClick={() => setFollowUpCount(count)}
                                        className={`py-2 rounded-xl font-mono text-xs font-semibold tabular-nums border transition-colors cursor-pointer ${
                                            active
                                                ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                                : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text) hover:bg-(--surface-sunken)'
                                        }`}
                                    >
                                        {count} 个
                                    </button>
                                );
                            })}
                        </div>
                    </div>
                </div>

                <AiProviderSelect value={aiProvider} onChange={setAiProvider} disabled={submitting}/>

                {error && (
                    <div
                        className="p-3 rounded-xl bg-(--danger-soft) border border-[color-mix(in_srgb,var(--danger)_28%,transparent)] flex items-start gap-2 text-xs text-(--danger)">
                        <AlertCircle className="w-4 h-4 shrink-0 mt-0.5"/>
                        <span>{error}</span>
                    </div>
                )}
            </div>
        </Modal>
    );
}
