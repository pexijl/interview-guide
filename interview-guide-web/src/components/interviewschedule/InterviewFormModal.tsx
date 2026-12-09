import React, {useEffect, useState} from 'react';
import {
    AlertCircle,
    Building2,
    CheckCircle2,
    ChevronLeft,
    ChevronRight,
    ClipboardList,
    Edit3,
    Phone,
    Sparkles,
    Trash2,
    Video,
} from 'lucide-react';
import type {InterviewFormData, InterviewType, ParseResponse,} from '../../types/interviewSchedule';
import {interviewScheduleApi} from '../../api/interviewSchedule';
import {
    formatDateTimeInputValue,
    formatFullDateTime,
    normalizeInterviewTimeForApi,
} from '../../pages/interviewSchedule';
import {Badge, Button, Input, Modal, Textarea} from '../ui';

interface InterviewFormModalProps {
    isOpen: boolean;
    onClose: () => void;
    onSubmit: (data: InterviewFormData) => Promise<void>;
    onDelete?: (id: number) => void;
    initialData?: InterviewFormData;
    initialModeTab?: 'ai' | 'manual';
    initialTime?: string;
    mode: 'create' | 'edit';
}

type Step = 'text' | 'parse-result' | 'form';
type ParseSource = 'auto' | 'feishu' | 'tencent' | 'zoom' | 'other';

const PARSE_EXAMPLES: { label: string; source: ParseSource; content: string }[] = [
    {
        label: '腾讯会议邀约示例',
        source: 'tencent',
        content: `【阿里巴巴】后端开发工程师一面邀请
候选人：张三
面试时间：2026-12-15 19:30
面试形式：视频面试（腾讯会议）
会议链接：https://meeting.tencent.com/dm/abc-defg-hij
面试轮次：第一轮技术面
面试官：李老师
备注：请提前10分钟入会，准备项目介绍与高并发系统设计案例。`,
    },
    {
        label: '飞书视频面示例',
        source: 'feishu',
        content: `字节跳动诚邀您参加「全栈研发工程师」第2轮视频面试
时间：2026年12月18日 15:00 - 16:00
飞书会议链接：https://vc.feishu.cn/j/884129301
面试官：王架构师
温馨提示：请确保网络与麦克风正常，现场包含手写算法题环节。`,
    },
];

const SOURCE_OPTIONS: { value: ParseSource; label: string }[] = [
    {value: 'auto', label: '自动识别'},
    {value: 'feishu', label: '飞书'},
    {value: 'tencent', label: '腾讯会议'},
    {value: 'zoom', label: 'Zoom'},
    {value: 'other', label: '邮件 / 其他'},
];

const TYPE_CARDS: {
    value: InterviewType;
    label: string;
    desc: string;
    icon: React.ComponentType<{ className?: string }>
}[] = [
    {value: 'VIDEO', label: '视频面试', desc: '腾讯会议 / 飞书 / Zoom', icon: Video},
    {value: 'ONSITE', label: '现场面试', desc: '线下到访公司面谈', icon: Building2},
    {value: 'PHONE', label: '电话面试', desc: '手机 / 语音沟通', icon: Phone},
];

function createEmptyForm(initialTime?: string): InterviewFormData {
    return {
        companyName: '',
        position: '',
        interviewTime: initialTime || '',
        interviewType: 'VIDEO',
        meetingLink: '',
        roundNumber: 1,
        interviewer: '',
        notes: '',
    };
}

export const InterviewFormModal: React.FC<InterviewFormModalProps> = ({
                                                                          isOpen,
                                                                          onClose,
                                                                          onSubmit,
                                                                          onDelete,
                                                                          initialData,
                                                                          initialModeTab = 'ai',
                                                                          initialTime,
                                                                          mode,
                                                                      }) => {
    const [step, setStep] = useState<Step>(
        mode === 'edit' || initialModeTab === 'manual' ? 'form' : 'text'
    );
    const [rawText, setRawText] = useState('');
    const [source, setSource] = useState<ParseSource>('auto');
    const [parseResult, setParseResult] = useState<ParseResponse | null>(null);
    const [parsing, setParsing] = useState(false);
    const [submitting, setSubmitting] = useState(false);
    const [submitError, setSubmitError] = useState<string | null>(null);
    const [formData, setFormData] = useState<InterviewFormData>(() =>
        initialData ? {...initialData} : createEmptyForm(initialTime)
    );

    useEffect(() => {
        if (!isOpen) return;
        const nextStep: Step = mode === 'edit' || initialModeTab === 'manual' ? 'form' : 'text';
        setStep(nextStep);
        setRawText('');
        setSource('auto');
        setParseResult(null);
        setSubmitError(null);
        setFormData(initialData ? {...initialData} : createEmptyForm(initialTime));
    }, [isOpen, mode, initialData, initialModeTab, initialTime]);

    const handleParse = async () => {
        if (!rawText.trim()) return;
        setParsing(true);
        setSubmitError(null);
        try {
            const apiSource = source === 'auto' ? undefined : source;
            const result = await interviewScheduleApi.parse(rawText, apiSource);
            setParseResult(result);

            if (result.success && result.data) {
                setFormData({
                    companyName: result.data.companyName || '',
                    position: result.data.position || '',
                    interviewTime: result.data.interviewTime || initialTime || '',
                    interviewType: result.data.interviewType || 'VIDEO',
                    meetingLink: result.data.meetingLink || '',
                    roundNumber: result.data.roundNumber || 1,
                    interviewer: result.data.interviewer || '',
                    notes: result.data.notes || '',
                });
            }
            setStep('parse-result');
        } catch (err) {
            console.error('Parse failed:', err);
            setParseResult({
                success: false,
                data: null,
                confidence: 0,
                parseMethod: 'ai',
                log: '解析请求失败，请检查网络或切换手动输入。',
            });
            setStep('parse-result');
        } finally {
            setParsing(false);
        }
    };

    const handleFormChange = <K extends keyof InterviewFormData>(
        field: K,
        value: InterviewFormData[K]
    ) => {
        setFormData((prev) => ({...prev, [field]: value}));
    };

    const submitPayload = async (data: InterviewFormData) => {
        setSubmitting(true);
        setSubmitError(null);
        try {
            const normalized: InterviewFormData = {
                ...data,
                companyName: data.companyName.trim(),
                position: data.position.trim(),
                interviewTime: normalizeInterviewTimeForApi(data.interviewTime),
                meetingLink: data.meetingLink?.trim() || undefined,
                interviewer: data.interviewer?.trim() || undefined,
                notes: data.notes?.trim() || undefined,
                roundNumber: Number.isFinite(data.roundNumber) && (data.roundNumber ?? 0) >= 1
                    ? data.roundNumber
                    : 1,
            };
            await onSubmit(normalized);
            onClose();
        } catch (err) {
            const message = err instanceof Error ? err.message : '保存失败，请重试';
            console.error('Submit failed:', err);
            setSubmitError(message);
        } finally {
            setSubmitting(false);
        }
    };

    const handleSubmit = async (e: React.SubmitEvent) => {
        e.preventDefault();
        await submitPayload(formData);
    };

    const canDirectSave = Boolean(
        parseResult?.success &&
        formData.companyName.trim() &&
        formData.position.trim() &&
        formData.interviewTime
    );

    const modalTitle = mode === 'edit' ? '编辑面试日程' : '添加面试日程';
    const modalDescription =
        mode === 'edit'
            ? '更新面试时间、会议链接或备忘信息，保存后立即同步日历。'
            : '支持 AI 一键解析飞书 / 腾讯会议 / Zoom 邀约，或手动录入。';

    return (
        <Modal
            open={isOpen}
            onClose={onClose}
            title={modalTitle}
            description={modalDescription}
            maxWidthClassName="max-w-2xl"
        >
            {/* 创建模式下的顶部双标签切换 */}
            {mode === 'create' && step !== 'parse-result' && (
                <div className="grid grid-cols-2 gap-2.5 mb-5">
                    <button
                        type="button"
                        onClick={() => setStep('text')}
                        className={`p-3.5 rounded-xl border text-left transition-all cursor-pointer ${
                            step === 'text'
                                ? 'ui-card--ai'
                                : 'border-(--border) bg-(--surface) hover:bg-(--surface-sunken)'
                        }`}
                    >
                        <div className="flex items-center gap-2.5">
                            <div
                                className={`w-8 h-8 rounded-lg flex items-center justify-center shrink-0 ${
                                    step === 'text'
                                        ? 'bg-(--primary) text-(--on-primary)'
                                        : 'bg-(--surface-sunken) text-(--text-subtle)'
                                }`}
                            >
                                <Sparkles className="w-4 h-4"/>
                            </div>
                            <div className="min-w-0">
                                <div className="text-sm font-semibold text-(--text)">AI 邀约解析</div>
                                <div className="text-xs text-(--text-muted) truncate">
                                    粘贴通知文本自动提取字段
                                </div>
                            </div>
                        </div>
                    </button>

                    <button
                        type="button"
                        onClick={() => setStep('form')}
                        className={`p-3.5 rounded-xl border text-left transition-all cursor-pointer ${
                            step === 'form'
                                ? 'border-(--text) bg-(--surface-sunken)'
                                : 'border-(--border) bg-(--surface) hover:bg-(--surface-sunken)'
                        }`}
                    >
                        <div className="flex items-center gap-2.5">
                            <div
                                className={`w-8 h-8 rounded-lg flex items-center justify-center shrink-0 ${
                                    step === 'form'
                                        ? 'bg-(--primary) text-(--on-primary)'
                                        : 'bg-(--surface-sunken) text-(--text-subtle)'
                                }`}
                            >
                                <Edit3 className="w-4 h-4"/>
                            </div>
                            <div className="min-w-0">
                                <div className="text-sm font-semibold text-(--text)">手动录入</div>
                                <div className="text-xs text-(--text-muted) truncate">
                                    逐项填写公司、时间与会议链接
                                </div>
                            </div>
                        </div>
                    </button>
                </div>
            )}

            {/* Step 1: AI 文本粘贴解析 */}
            {step === 'text' && (
                <div className="space-y-4">
                    {/* 来源平台选择 */}
                    <div className="space-y-2">
                        <label className="text-xs font-semibold text-(--text-subtle)">
                            邀约来源（可选，有助于提升解析精度）
                        </label>
                        <div className="flex flex-wrap gap-1.5">
                            {SOURCE_OPTIONS.map((opt) => {
                                const active = source === opt.value;
                                return (
                                    <button
                                        key={opt.value}
                                        type="button"
                                        onClick={() => setSource(opt.value)}
                                        className={`px-3 py-1 rounded-full text-xs font-medium border transition-colors cursor-pointer ${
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

                    {/* 粘贴输入框 + 示例快捷填入 */}
                    <div className="space-y-2">
                        <div className="flex flex-wrap items-center justify-between gap-2">
                            <label
                                htmlFor="schedule-invite-textarea"
                                className="text-xs font-semibold text-(--text-subtle)"
                            >
                                面试邀约原文
                            </label>
                            <div className="flex items-center gap-2">
                                {PARSE_EXAMPLES.map((example) => (
                                    <button
                                        key={example.label}
                                        type="button"
                                        onClick={() => {
                                            setRawText(example.content);
                                            setSource(example.source);
                                        }}
                                        className="text-xs font-medium text-(--text-subtle) hover:text-(--text) underline underline-offset-4 cursor-pointer"
                                    >
                                        {example.label}
                                    </button>
                                ))}
                            </div>
                        </div>

                        <Textarea
                            id="schedule-invite-textarea"
                            value={rawText}
                            onChange={(e) => setRawText(e.target.value)}
                            rows={7}
                            placeholder="直接粘贴飞书、腾讯会议、Zoom、Boss 直聘或企业邮件里的面试邀约通知..."
                        />
                        <div className="flex items-center justify-between text-[11px] text-(--text-muted)">
                            <span>自动识别公司、岗位、日期时间、轮次、面试官与会议链接</span>
                            <span className="font-mono tabular-nums">{rawText.length} 字</span>
                        </div>
                    </div>

                    <div className="flex items-center justify-end gap-2 pt-3 border-t border-(--border)">
                        <Button variant="ghost" onClick={onClose}>
                            取消
                        </Button>
                        <Button
                            variant="ai"
                            loading={parsing}
                            disabled={!rawText.trim() || parsing}
                            onClick={handleParse}
                        >
                            {!parsing && <Sparkles className="w-4 h-4"/>}
                            {parsing ? 'AI 正在提取字段...' : '开始智能解析'}
                        </Button>
                    </div>
                </div>
            )}

            {/* Step 2: 解析结果确认 */}
            {step === 'parse-result' && parseResult && (
                <div className="space-y-4">
                    <div
                        className={`p-4 rounded-xl border ${
                            parseResult.success
                                ? 'bg-(--success-soft) border-[color-mix(in_srgb,var(--success)_28%,transparent)]'
                                : 'bg-(--danger-soft) border-[color-mix(in_srgb,var(--danger)_28%,transparent)]'
                        }`}
                    >
                        <div className="flex items-center justify-between gap-2 mb-3">
                            <div className="flex items-center gap-2">
                                {parseResult.success ? (
                                    <CheckCircle2 className="w-5 h-5 text-(--success)"/>
                                ) : (
                                    <AlertCircle className="w-5 h-5 text-(--danger)"/>
                                )}
                                <span className="text-sm font-semibold text-(--text)">
                                    {parseResult.success ? '解析成功，已自动回填表单' : '未能完整解析该文本'}
                                </span>
                            </div>
                            {parseResult.success && (
                                <div className="flex items-center gap-2">
                                    <Badge variant="neutral">
                                        {parseResult.parseMethod === 'rule' ? '规则引擎' : 'AI 语义解析'}
                                    </Badge>
                                    <span className="font-mono text-xs font-semibold tabular-nums text-(--success)">
                                        置信度 {Math.round(parseResult.confidence * 100)}%
                                    </span>
                                </div>
                            )}
                        </div>

                        {parseResult.success && parseResult.data && (
                            <div
                                className="grid grid-cols-1 sm:grid-cols-2 gap-2.5 p-3.5 rounded-xl bg-(--surface) border border-(--border) text-xs">
                                <div>
                                    <span className="text-(--text-muted)">公司：</span>
                                    <span className="font-semibold text-(--text)">
                                        {parseResult.data.companyName || '未识别'}
                                    </span>
                                </div>
                                <div>
                                    <span className="text-(--text-muted)">岗位：</span>
                                    <span className="font-semibold text-(--text)">
                                        {parseResult.data.position || '未识别'}
                                    </span>
                                </div>
                                <div className="sm:col-span-2">
                                    <span className="text-(--text-muted)">时间：</span>
                                    <span className="font-semibold text-(--text) tabular-nums">
                                        {parseResult.data.interviewTime
                                            ? formatFullDateTime(parseResult.data.interviewTime)
                                            : '未识别，请在下一步补全'}
                                    </span>
                                </div>
                                {parseResult.data.meetingLink && (
                                    <div className="sm:col-span-2 truncate">
                                        <span className="text-(--text-muted)">会议链接：</span>
                                        <span className="font-mono text-(--info)">
                                            {parseResult.data.meetingLink}
                                        </span>
                                    </div>
                                )}
                            </div>
                        )}
                    </div>

                    {parseResult.log && (
                        <details className="rounded-xl border border-(--border) bg-(--surface-sunken) p-3">
                            <summary
                                className="cursor-pointer text-xs font-medium text-(--text-subtle) hover:text-(--text) flex items-center gap-1.5">
                                <ClipboardList className="w-3.5 h-3.5"/>
                                查看解析日志
                            </summary>
                            <pre
                                className="mt-2.5 p-3 rounded-lg bg-(--surface) border border-(--border) text-[11px] font-mono text-(--text-subtle) whitespace-pre-wrap overflow-auto max-h-40">
                                {parseResult.log}
                            </pre>
                        </details>
                    )}

                    {submitError && (
                        <div
                            className="p-3 rounded-xl bg-(--danger-soft) border border-[color-mix(in_srgb,var(--danger)_30%,transparent)] flex items-center gap-2 text-xs text-(--danger)">
                            <AlertCircle className="w-4 h-4 shrink-0"/>
                            <span>{submitError}</span>
                        </div>
                    )}

                    <div className="flex flex-wrap items-center justify-between gap-2 pt-3 border-t border-(--border)">
                        <Button
                            variant="ghost"
                            size="sm"
                            onClick={() => setStep('text')}
                        >
                            <ChevronLeft className="w-4 h-4"/>
                            重新粘贴
                        </Button>
                        <div className="flex items-center gap-2">
                            <Button
                                variant="secondary"
                                size="sm"
                                onClick={() => setStep('form')}
                            >
                                {parseResult.success ? '微调详情' : '改为手动填写'}
                                <ChevronRight className="w-4 h-4"/>
                            </Button>
                            {canDirectSave && (
                                <Button
                                    variant="primary"
                                    size="sm"
                                    loading={submitting}
                                    onClick={() => submitPayload(formData)}
                                >
                                    确认并立即保存
                                </Button>
                            )}
                        </div>
                    </div>
                </div>
            )}

            {/* Step 3: 表单填写 / 编辑 */}
            {step === 'form' && (
                <form onSubmit={handleSubmit} className="space-y-4">
                    <div className="grid grid-cols-1 sm:grid-cols-2 gap-3.5">
                        <div className="space-y-1.5">
                            <label className="text-xs font-semibold text-(--text-subtle)">
                                公司名称 <span className="text-(--danger)">*</span>
                            </label>
                            <Input
                                type="text"
                                required
                                placeholder="例如：字节跳动 / 阿里巴巴"
                                value={formData.companyName}
                                onChange={(e) => handleFormChange('companyName', e.target.value)}
                            />
                        </div>

                        <div className="space-y-1.5">
                            <label className="text-xs font-semibold text-(--text-subtle)">
                                面试岗位 <span className="text-(--danger)">*</span>
                            </label>
                            <Input
                                type="text"
                                required
                                placeholder="例如：后端开发工程师"
                                value={formData.position}
                                onChange={(e) => handleFormChange('position', e.target.value)}
                            />
                        </div>
                    </div>

                    <div className="grid grid-cols-1 sm:grid-cols-2 gap-3.5">
                        <div className="space-y-1.5">
                            <label className="text-xs font-semibold text-(--text-subtle)">
                                面试时间 <span className="text-(--danger)">*</span>
                            </label>
                            <Input
                                type="datetime-local"
                                required
                                value={formatDateTimeInputValue(formData.interviewTime)}
                                onChange={(e) => handleFormChange('interviewTime', e.target.value)}
                            />
                        </div>

                        <div className="grid grid-cols-2 gap-2.5">
                            <div className="space-y-1.5">
                                <label className="text-xs font-semibold text-(--text-subtle)">
                                    第几轮
                                </label>
                                <Input
                                    type="number"
                                    min={1}
                                    max={20}
                                    value={formData.roundNumber ?? 1}
                                    onChange={(e) => {
                                        const parsed = Number.parseInt(e.target.value, 10);
                                        handleFormChange('roundNumber', Number.isNaN(parsed) ? 1 : parsed);
                                    }}
                                />
                            </div>
                            <div className="space-y-1.5">
                                <label className="text-xs font-semibold text-(--text-subtle)">
                                    面试官
                                </label>
                                <Input
                                    type="text"
                                    placeholder="可选"
                                    value={formData.interviewer ?? ''}
                                    onChange={(e) => handleFormChange('interviewer', e.target.value)}
                                />
                            </div>
                        </div>
                    </div>

                    {/* 面试形式三选一卡片 */}
                    <div className="space-y-1.5">
                        <label className="text-xs font-semibold text-(--text-subtle)">面试形式</label>
                        <div className="grid grid-cols-3 gap-2">
                            {TYPE_CARDS.map(({value, label, desc, icon: Icon}) => {
                                const active = (formData.interviewType ?? 'VIDEO') === value;
                                return (
                                    <button
                                        key={value}
                                        type="button"
                                        onClick={() => handleFormChange('interviewType', value)}
                                        className={`p-2.5 rounded-xl border text-left transition-all cursor-pointer ${
                                            active
                                                ? 'border-(--text) bg-(--surface-sunken)'
                                                : 'border-(--border) bg-(--surface) hover:bg-(--surface-sunken)'
                                        }`}
                                    >
                                        <div className="flex items-center gap-1.5 text-xs font-semibold text-(--text)">
                                            <Icon className="w-3.5 h-3.5 shrink-0"/>
                                            <span>{label}</span>
                                        </div>
                                        <div className="text-[11px] text-(--text-muted) mt-0.5 truncate">
                                            {desc}
                                        </div>
                                    </button>
                                );
                            })}
                        </div>
                    </div>

                    <div className="space-y-1.5">
                        <label className="text-xs font-semibold text-(--text-subtle)">
                            会议链接 / 面试地址
                        </label>
                        <Input
                            type="url"
                            placeholder="https://meeting.tencent.com/..."
                            value={formData.meetingLink ?? ''}
                            onChange={(e) => handleFormChange('meetingLink', e.target.value)}
                        />
                    </div>

                    <div className="space-y-1.5">
                        <label className="text-xs font-semibold text-(--text-subtle)">
                            备忘录与准备重点
                        </label>
                        <Textarea
                            rows={3}
                            placeholder="记录面试重点、需复习的项目难点或提问清单..."
                            value={formData.notes ?? ''}
                            onChange={(e) => handleFormChange('notes', e.target.value)}
                        />
                    </div>

                    {submitError && (
                        <div
                            className="p-3 rounded-xl bg-(--danger-soft) border border-[color-mix(in_srgb,var(--danger)_30%,transparent)] flex items-center gap-2 text-xs text-(--danger)">
                            <AlertCircle className="w-4 h-4 shrink-0"/>
                            <span>{submitError}</span>
                        </div>
                    )}

                    <div className="flex items-center justify-between gap-2 pt-3 border-t border-(--border)">
                        {mode === 'edit' && onDelete && initialData?.id ? (
                            <Button
                                variant="danger"
                                size="sm"
                                onClick={() => onDelete(initialData.id!)}
                            >
                                <Trash2 className="w-3.5 h-3.5"/>
                                删除日程
                            </Button>
                        ) : (
                            <div/>
                        )}

                        <div className="flex items-center gap-2">
                            <Button variant="ghost" size="sm" onClick={onClose}>
                                取消
                            </Button>
                            <Button type="submit" variant="primary" size="sm" loading={submitting}>
                                {mode === 'edit' ? '保存修改' : '创建日程'}
                            </Button>
                        </div>
                    </div>
                </form>
            )}
        </Modal>
    );
};
