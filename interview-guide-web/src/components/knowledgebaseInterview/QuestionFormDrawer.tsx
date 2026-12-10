import {type SubmitEvent, useEffect} from 'react';
import {AlertCircle, FileText, X} from 'lucide-react';
import type {
    KnowledgeBaseQuestion,
    KnowledgeBaseQuestionFollowUp,
    KnowledgeBaseQuestionStatus,
    SaveKnowledgeBaseQuestionRequest,
} from '../../api/knowledgebase';
import {DIFFICULTY_OPTIONS, INPUT_CLASS, STATUS_OPTIONS,} from '../../constants/knowledgebaseInterview';
import {Button} from '../ui';

export interface QuestionFormState {
    difficulty: string;
    type: string;
    category: string;
    question: string;
    topicSummary: string;
    referenceAnswer: string;
    keyPoints: string;
    scoringRubric: string;
    followUps: string;
    sourceContext: string;
    status: KnowledgeBaseQuestionStatus;
}

export function emptyQuestionForm(
    defaults?: Partial<Pick<QuestionFormState, 'difficulty' | 'category'>>
): QuestionFormState {
    return {
        difficulty: defaults?.difficulty || 'mid',
        type: 'KNOWLEDGE_BASE',
        category: defaults?.category || '',
        question: '',
        topicSummary: '',
        referenceAnswer: '',
        keyPoints: '',
        scoringRubric: '',
        followUps: '',
        sourceContext: '',
        status: 'DRAFT',
    };
}

function linesToArray(value: string): string[] {
    return value.split('\n').map(item => item.trim()).filter(Boolean);
}

function arrayToLines(values?: string[]): string {
    return (values ?? []).join('\n');
}

function followUpsToText(followUps: KnowledgeBaseQuestionFollowUp[]): string {
    return followUps
        .map(item => [
            item.question,
            item.referenceAnswer || '',
            (item.keyPoints || []).join(','),
            item.scoringRubric || '',
        ].join(' | '))
        .join('\n');
}

function textToFollowUps(value: string): KnowledgeBaseQuestionFollowUp[] {
    return linesToArray(value).map(line => {
        const [question, referenceAnswer, keyPoints, scoringRubric] = line.split('|').map(item => item.trim());
        return {
            question,
            referenceAnswer: referenceAnswer || null,
            keyPoints: keyPoints ? keyPoints.split(',').map(item => item.trim()).filter(Boolean) : [],
            scoringRubric: scoringRubric || null,
        };
    });
}

export function formFromQuestion(question: KnowledgeBaseQuestion): QuestionFormState {
    return {
        difficulty: question.difficulty,
        type: question.type || '',
        category: question.category || '',
        question: question.question,
        topicSummary: question.topicSummary || '',
        referenceAnswer: question.referenceAnswer || '',
        keyPoints: arrayToLines(question.keyPoints),
        scoringRubric: question.scoringRubric || '',
        followUps: followUpsToText(question.followUps),
        sourceContext: question.sourceContext || '',
        status: question.status,
    };
}

export function buildQuestionPayload(form: QuestionFormState): SaveKnowledgeBaseQuestionRequest {
    return {
        difficulty: form.difficulty,
        type: form.type.trim() || null,
        category: form.category.trim(),
        question: form.question.trim(),
        topicSummary: form.topicSummary.trim() || null,
        referenceAnswer: form.referenceAnswer.trim() || null,
        keyPoints: linesToArray(form.keyPoints),
        scoringRubric: form.scoringRubric.trim() || null,
        followUps: textToFollowUps(form.followUps),
        sourceContext: form.sourceContext.trim() || null,
        status: form.status,
    };
}

interface QuestionFormDrawerProps {
    form: QuestionFormState;
    editing: boolean;
    saving: boolean;
    error: string;
    categoryOptions?: string[];
    onChange: (form: QuestionFormState) => void;
    onClose: () => void;
    onSubmit: (event: SubmitEvent) => void;
}

export default function QuestionFormDrawer({
                                               form,
                                               editing,
                                               saving,
                                               error,
                                               categoryOptions = [],
                                               onChange,
                                               onClose,
                                               onSubmit,
                                           }: QuestionFormDrawerProps) {
    useEffect(() => {
        const onKeyDown = (event: KeyboardEvent) => {
            if (event.key === 'Escape' && !saving) {
                onClose();
            }
        };
        window.addEventListener('keydown', onKeyDown);
        return () => window.removeEventListener('keydown', onKeyDown);
    }, [onClose, saving]);

    return (
        <div className="fixed inset-0 z-(--z-drawer)">
            <button
                type="button"
                className="absolute inset-0 bg-(--scrim-default) backdrop-blur-[2px]"
                onClick={() => {
                    if (!saving) onClose();
                }}
                aria-label="关闭题目表单"
            />
            <form
                onSubmit={onSubmit}
                className="absolute right-0 top-0 h-full w-full max-w-2xl flex flex-col bg-(--surface) text-(--text) shadow-(--shadow-lg) border-l border-(--border)"
            >
                <div className="px-6 py-4 border-b border-(--border) flex items-center justify-between gap-4 shrink-0">
                    <div>
                        <h2 className="text-base font-semibold text-(--text)">
                            {editing ? '编辑专项题目' : '新增专项题目'}
                        </h2>
                        <p className="text-xs text-(--text-muted) mt-0.5">
                            维护题干、参考答案、评分要点与深度追问
                        </p>
                    </div>
                    <button
                        type="button"
                        onClick={onClose}
                        disabled={saving}
                        aria-label="关闭"
                        className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                    >
                        <X className="w-4 h-4"/>
                    </button>
                </div>

                <div className="p-6 space-y-4 overflow-y-auto flex-1">
                    <div className="grid grid-cols-1 md:grid-cols-2 gap-3.5">
                        <Field label="难度">
                            <select
                                value={form.difficulty}
                                onChange={(event) => onChange({...form, difficulty: event.target.value})}
                                className={INPUT_CLASS}
                            >
                                {DIFFICULTY_OPTIONS.map((option) => (
                                    <option key={option.value} value={option.value}>{option.label}</option>
                                ))}
                            </select>
                        </Field>
                        <Field label="状态">
                            <select
                                value={form.status}
                                onChange={(event) =>
                                    onChange({
                                        ...form,
                                        status: event.target.value as KnowledgeBaseQuestionStatus,
                                    })
                                }
                                className={INPUT_CLASS}
                            >
                                {STATUS_OPTIONS.filter((option) => option.value).map((option) => (
                                    <option key={option.value} value={option.value}>{option.label}</option>
                                ))}
                            </select>
                        </Field>
                    </div>

                    <Field label="考核方向（用于筛选与专项面试抽题）" required>
                        <input
                            value={form.category}
                            list="knowledge-base-question-category-options"
                            onChange={(event) => onChange({...form, category: event.target.value})}
                            className={INPUT_CLASS}
                            placeholder="例如：系统架构 / Redis / JVM 调优"
                        />
                        {categoryOptions.length > 0 && (
                            <datalist id="knowledge-base-question-category-options">
                                {categoryOptions.map((category) => (
                                    <option key={category} value={category}/>
                                ))}
                            </datalist>
                        )}
                        <p className="mt-1 text-[11px] text-(--text-muted)">
                            可输入新方向，或从已有方向联想中选择。
                        </p>
                    </Field>

                    <Field label="题干" required>
                        <textarea
                            value={form.question}
                            onChange={(event) => onChange({...form, question: event.target.value})}
                            className={`${INPUT_CLASS} min-h-24 resize-y`}
                            placeholder="输入清晰的面试主问题..."
                        />
                    </Field>

                    <Field label="参考答案">
                        <textarea
                            value={form.referenceAnswer}
                            onChange={(event) => onChange({...form, referenceAnswer: event.target.value})}
                            className={`${INPUT_CLASS} min-h-28 resize-y`}
                            placeholder="填写结构化参考答案，便于复盘与评分对照..."
                        />
                    </Field>

                    <Field label="评分要点（每行一条）">
                        <textarea
                            value={form.keyPoints}
                            onChange={(event) => onChange({...form, keyPoints: event.target.value})}
                            className={`${INPUT_CLASS} min-h-20 resize-y`}
                            placeholder="例如：&#10;说明缓存穿透、击穿与雪崩的区别&#10;给出布隆过滤器或逻辑过期落地方案"
                        />
                    </Field>

                    <Field label="评分规则">
                        <textarea
                            value={form.scoringRubric}
                            onChange={(event) => onChange({...form, scoringRubric: event.target.value})}
                            className={`${INPUT_CLASS} min-h-20 resize-y`}
                            placeholder="描述高分、及格与扣分边界..."
                        />
                    </Field>

                    <Field label="深度追问（每行：题干 | 参考答案 | 要点1,要点2 | 评分规则）">
                        <textarea
                            value={form.followUps}
                            onChange={(event) => onChange({...form, followUps: event.target.value})}
                            className={`${INPUT_CLASS} min-h-24 resize-y font-mono text-xs`}
                        />
                    </Field>

                    {error && (
                        <div
                            className="p-3 rounded-xl bg-(--danger-soft) border border-[color-mix(in_srgb,var(--danger)_28%,transparent)] flex items-start gap-2 text-xs text-(--danger)">
                            <AlertCircle className="w-4 h-4 shrink-0 mt-0.5"/>
                            <span>{error}</span>
                        </div>
                    )}
                </div>

                <div
                    className="px-6 py-4 border-t border-(--border) flex items-center justify-end gap-2 shrink-0 bg-(--surface)">
                    <Button variant="ghost" onClick={onClose} disabled={saving}>
                        取消
                    </Button>
                    <Button type="submit" variant="primary" loading={saving}>
                        {!saving && <FileText className="w-4 h-4"/>}
                        {editing ? '保存修改' : '创建题目'}
                    </Button>
                </div>
            </form>
        </div>
    );
}

function Field({
                   label,
                   required = false,
                   children,
               }: {
    label: string;
    required?: boolean;
    children: React.ReactNode;
}) {
    return (
        <label className="block space-y-1.5">
            <span className="block text-xs font-semibold text-(--text-subtle)">
                {label}
                {required && <span className="text-(--danger) ml-0.5">*</span>}
            </span>
            {children}
        </label>
    );
}
