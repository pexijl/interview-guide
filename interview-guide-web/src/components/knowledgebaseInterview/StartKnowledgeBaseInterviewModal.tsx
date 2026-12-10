import {useEffect, useState} from 'react';
import {AlertCircle, CheckCircle2, Loader2, Play} from 'lucide-react';
import type {KnowledgeBaseInterviewCapacityResponse, KnowledgeBaseItem,} from '../../api/knowledgebase';
import {knowledgeBaseApi} from '../../api/knowledgebase';
import {
    DEFAULT_DIFFICULTY,
    DIFFICULTY_OPTIONS,
    FOLLOW_UP_COUNT_OPTIONS,
    INPUT_CLASS,
    MAIN_QUESTION_COUNT_OPTIONS,
} from '../../constants/knowledgebaseInterview';
import {getSelectedCapacity, getStrictCapacityMessage} from './interviewCapacity';
import {AiProviderSelect} from '../AiProviderSelect';
import {Button, Modal} from '../ui';

export interface StartInterviewConfig {
    category: string; // 空字符串表示覆盖全部方向
    difficulty: string;
    mainQuestionCount: number;
    followUpCount: number;
    aiProvider?: string;
}

interface StartKnowledgeBaseInterviewModalProps {
    open: boolean;
    knowledgeBase: KnowledgeBaseItem | null;
    defaultDifficulty?: string;
    starting: boolean;
    error: string;
    onClose: () => void;
    onStart: (config: StartInterviewConfig) => void;
}

export default function StartKnowledgeBaseInterviewModal({
                                                             open,
                                                             knowledgeBase,
                                                             defaultDifficulty = DEFAULT_DIFFICULTY,
                                                             starting,
                                                             error,
                                                             onClose,
                                                             onStart,
                                                         }: StartKnowledgeBaseInterviewModalProps) {
    const [aiProvider, setAiProvider] = useState('');
    const [category, setCategory] = useState('');
    const [difficulty, setDifficulty] = useState(defaultDifficulty);
    const [mainQuestionCount, setMainQuestionCount] = useState(5);
    const [followUpCount, setFollowUpCount] = useState(1);
    const [capacity, setCapacity] = useState<KnowledgeBaseInterviewCapacityResponse | null>(null);
    const [loadingCapacity, setLoadingCapacity] = useState(false);
    const [loadError, setLoadError] = useState('');

    useEffect(() => {
        if (!open || !knowledgeBase) {
            setCapacity(null);
            setLoadError('');
            return;
        }
        setAiProvider('');
        setCategory('');
        setDifficulty(defaultDifficulty);
        setMainQuestionCount(5);
        setFollowUpCount(1);
    }, [open, knowledgeBase, defaultDifficulty]);

    useEffect(() => {
        if (!open || !knowledgeBase) return;
        let cancelled = false;
        setLoadingCapacity(true);
        setCapacity(null);
        setLoadError('');
        knowledgeBaseApi
            .getInterviewCapacity(knowledgeBase.id, {
                category: category || undefined,
                difficulty,
                mainQuestionCount,
            })
            .then((result) => {
                if (!cancelled) setCapacity(result);
            })
            .catch((err) => {
                if (!cancelled) {
                    setLoadError(err instanceof Error ? err.message : '加载面试容量失败');
                }
            })
            .finally(() => {
                if (!cancelled) setLoadingCapacity(false);
            });
        return () => {
            cancelled = true;
        };
    }, [open, knowledgeBase, category, difficulty, mainQuestionCount]);

    const followUpOptions = capacity?.followUpOptions ?? [];
    const selectedCapacity = getSelectedCapacity(followUpOptions, followUpCount);
    const availableCount = selectedCapacity?.availableQuestionCount ?? 0;
    const canStart = selectedCapacity?.selectable === true && !loadingCapacity;
    const categoryOptions = capacity?.categories ?? [];
    const selectedCategoryMissing =
        Boolean(category) && !categoryOptions.some((option) => option.category === category);

    return (
        <Modal
            open={open}
            onClose={() => {
                if (!starting) onClose();
            }}
            title="开始专项面试"
            description={
                knowledgeBase
                    ? `从「${knowledgeBase.name}」的已启用题库抽题并按评分规则逐题评估`
                    : '从已启用题库抽题并评估'
            }
            maxWidthClassName="max-w-lg"
            closeOnBackdrop={!starting}
            footer={
                <>
                    <Button variant="ghost" onClick={onClose} disabled={starting}>
                        取消
                    </Button>
                    <Button
                        variant="primary"
                        loading={starting}
                        disabled={!canStart || starting || loadingCapacity}
                        onClick={() =>
                            onStart({
                                category,
                                difficulty,
                                mainQuestionCount,
                                followUpCount,
                                aiProvider: aiProvider || undefined,
                            })
                        }
                    >
                        {!starting && <Play className="w-4 h-4"/>}
                        {starting ? '正在创建会话...' : '进入专项面试'}
                    </Button>
                </>
            }
        >
            <div className="space-y-4">
                {/* 方向选择 */}
                <label className="block space-y-1.5">
                    <span className="text-xs font-semibold text-(--text-subtle)">考核方向</span>
                    <select
                        value={category}
                        onChange={(event) => setCategory(event.target.value)}
                        className={INPUT_CLASS}
                        disabled={loadingCapacity}
                    >
                        <option value="">全部方向</option>
                        {selectedCategoryMissing && (
                            <option value={category}>{category}（当前难度 0 题）</option>
                        )}
                        {categoryOptions.map((item) => (
                            <option key={item.category} value={item.category}>
                                {item.category}（{item.availableQuestionCount} 题可用）
                            </option>
                        ))}
                    </select>
                </label>

                {/* 难度按钮组 */}
                <div className="space-y-1.5">
                    <span className="text-xs font-semibold text-(--text-subtle)">目标难度</span>
                    <div className="grid grid-cols-3 gap-2">
                        {DIFFICULTY_OPTIONS.map((opt) => {
                            const active = difficulty === opt.value;
                            return (
                                <button
                                    key={opt.value}
                                    type="button"
                                    onClick={() => setDifficulty(opt.value)}
                                    className={`py-2 rounded-xl text-xs font-semibold border transition-colors cursor-pointer ${
                                        active
                                            ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                            : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text) hover:bg-(--surface-sunken)'
                                    }`}
                                >
                                    {opt.label}
                                </button>
                            );
                        })}
                    </div>
                </div>

                {/* 主问题数 */}
                <div className="space-y-1.5">
                    <span className="text-xs font-semibold text-(--text-subtle)">主问题数量</span>
                    <div className="grid grid-cols-5 gap-2">
                        {MAIN_QUESTION_COUNT_OPTIONS.map((count) => {
                            const active = mainQuestionCount === count;
                            return (
                                <button
                                    key={count}
                                    type="button"
                                    onClick={() => setMainQuestionCount(count)}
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

                {/* 每题追问数（含实时容量状态） */}
                <div className="space-y-1.5">
                    <span className="text-xs font-semibold text-(--text-subtle)">每题追问深度</span>
                    <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
                        {FOLLOW_UP_COUNT_OPTIONS.map((count) => {
                            const optionCapacity = getSelectedCapacity(followUpOptions, count);
                            const active = followUpCount === count;
                            const disabled = optionCapacity ? !optionCapacity.selectable : false;
                            return (
                                <button
                                    key={count}
                                    type="button"
                                    disabled={disabled}
                                    onClick={() => setFollowUpCount(count)}
                                    className={`p-2 rounded-xl border text-center transition-colors cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed ${
                                        active
                                            ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                            : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text) hover:bg-(--surface-sunken)'
                                    }`}
                                >
                                    <div className="font-mono text-xs font-semibold tabular-nums">
                                        {count} 个追问
                                    </div>
                                    <div
                                        className={`text-[10px] font-mono tabular-nums mt-0.5 ${active ? 'opacity-80' : 'text-(--text-muted)'}`}>
                                        {optionCapacity ? `${optionCapacity.availableQuestionCount} 题可用` : '统计中'}
                                    </div>
                                </button>
                            );
                        })}
                    </div>
                </div>

                {/* AI Provider */}
                <AiProviderSelect value={aiProvider} onChange={setAiProvider} disabled={starting}/>

                {/* 实时可用题量校验卡片 */}
                <div
                    className={`rounded-xl border px-4 py-3 text-xs leading-relaxed ${
                        loadingCapacity
                            ? 'bg-(--surface-sunken) border-(--border) text-(--text-subtle)'
                            : canStart
                                ? 'bg-(--success-soft) border-[color-mix(in_srgb,var(--success)_28%,transparent)] text-(--text)'
                                : 'bg-(--danger-soft) border-[color-mix(in_srgb,var(--danger)_28%,transparent)] text-(--danger)'
                    }`}
                >
                    {loadingCapacity ? (
                        <span className="inline-flex items-center gap-2">
                            <Loader2 className="w-4 h-4 animate-spin"/>
                            正在校验当前筛选条件下的可用题量…
                        </span>
                    ) : canStart ? (
                        <div className="flex items-center gap-2">
                            <CheckCircle2 className="w-4 h-4 text-(--success) shrink-0"/>
                            <span>
                                题库容量充足：当前条件共有{' '}
                                <strong
                                    className="font-mono tabular-nums text-(--success)">{availableCount}</strong>{' '}
                                道主问题可随机抽取。
                            </span>
                        </div>
                    ) : (
                        <div className="flex items-start gap-2">
                            <AlertCircle className="w-4 h-4 shrink-0 mt-0.5"/>
                            <div>
                                <div className="font-semibold">
                                    当前条件仅有 {availableCount} 道可用主问题
                                </div>
                                <div className="mt-0.5 opacity-90">
                                    {getStrictCapacityMessage(followUpOptions, followUpCount, mainQuestionCount)}
                                </div>
                            </div>
                        </div>
                    )}
                    {loadError && <p className="mt-1.5 text-(--danger)">{loadError}</p>}
                </div>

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
