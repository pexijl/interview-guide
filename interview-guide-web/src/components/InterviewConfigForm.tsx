import {ChevronDown, ChevronUp, FileText, Loader2, Mic, Sparkles} from 'lucide-react';
import {
    CUSTOM_SKILL_ID,
    DIFFICULTY_OPTIONS,
    type InterviewMode,
    useInterviewConfig,
} from '../hooks/useInterviewConfig';
import {getSkillIcon} from '../utils/skillIcons';
import {AiProviderSelect} from './AiProviderSelect';
import {Badge, Button, Select, Textarea} from './ui';

type InterviewConfigHandle = ReturnType<typeof useInterviewConfig>;

interface InterviewConfigFormProps {
    config: InterviewConfigHandle;
    hideModeSwitch?: boolean;
}

export function InterviewConfigForm({
                                        config,
                                        hideModeSwitch = false,
                                    }: InterviewConfigFormProps) {
    return (
        <div className="space-y-5">
            {/* 面试模式 */}
            {!hideModeSwitch && (
                <div className="space-y-2">
                    <span className="text-xs font-medium text-(--text-muted)">面试模式</span>
                    <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                        {(
                            [
                                {
                                    value: 'text' as InterviewMode,
                                    label: '文字面试',
                                    desc: '结构化问答与追问，推荐日常训练',
                                    icon: FileText,
                                    recommended: true,
                                },
                                {
                                    value: 'voice' as InterviewMode,
                                    label: '语音面试',
                                    desc: '实时语音对话，模拟临场压力',
                                    icon: Mic,
                                    recommended: false,
                                },
                            ] as const
                        ).map((opt) => {
                            const Icon = opt.icon;
                            const selected = config.mode === opt.value;
                            return (
                                <button
                                    key={opt.value}
                                    type="button"
                                    aria-pressed={selected}
                                    onClick={() => config.setMode(opt.value)}
                                    className={[
                                        'flex items-start gap-3 p-3.5 rounded-md text-left transition-colors cursor-pointer border',
                                        selected
                                            ? 'border-(--text) bg-(--surface-sunken)'
                                            : 'border-(--border) bg-(--surface) hover:border-(--text-muted)',
                                    ].join(' ')}
                                >
                                    <Icon className="w-4 h-4 mt-0.5 text-(--text) shrink-0"/>
                                    <div className="min-w-0">
                                        <div className="flex items-center gap-2">
                                            <span
                                                className="text-sm font-semibold text-(--text)">{opt.label}</span>
                                            {opt.recommended && <Badge variant="success">推荐</Badge>}
                                        </div>
                                        <p className="text-xs text-(--text-muted) mt-0.5">{opt.desc}</p>
                                    </div>
                                </button>
                            );
                        })}
                    </div>
                </div>
            )}

            {/* 面试方向 */}
            <div className="space-y-2">
                <span className="text-xs font-medium text-(--text-muted)">面试方向</span>
                {config.loadingSkills ? (
                    <div className="flex items-center gap-2 py-4 text-xs text-(--text-muted)">
                        <Loader2 className="w-4 h-4 animate-spin"/>
                        正在加载方向...
                    </div>
                ) : (
                    <div className="grid grid-cols-2 sm:grid-cols-3 gap-2">
                        {config.skills.map((skill) => {
                            const selected = config.skillId === skill.id;
                            const IconComponent = getSkillIcon(skill.id);
                            return (
                                <button
                                    key={skill.id}
                                    type="button"
                                    aria-pressed={selected}
                                    onClick={() => config.setSkillId(skill.id)}
                                    className={[
                                        'flex items-center gap-2.5 px-3 py-2.5 rounded-md text-left transition-colors cursor-pointer border',
                                        selected
                                            ? 'border-(--text) bg-(--surface-sunken)'
                                            : 'border-(--border) bg-(--surface) hover:border-(--text-muted)',
                                    ].join(' ')}
                                >
                                    {IconComponent ? (
                                        <IconComponent className="w-4 h-4 text-(--text) shrink-0"/>
                                    ) : (
                                        <span className="text-sm shrink-0">{skill.display?.icon || '📋'}</span>
                                    )}
                                    <div className="min-w-0">
                                        <p className="text-xs font-semibold text-(--text) truncate">{skill.name}</p>
                                        <p className="text-[11px] text-(--text-muted) truncate">{skill.description}</p>
                                    </div>
                                </button>
                            );
                        })}
                        <button
                            type="button"
                            aria-pressed={config.isCustomSkill}
                            onClick={() => config.setSkillId(CUSTOM_SKILL_ID)}
                            className={[
                                'flex items-center gap-2.5 px-3 py-2.5 rounded-md text-left transition-colors cursor-pointer border border-dashed',
                                config.isCustomSkill
                                    ? 'border-(--text) bg-(--surface-sunken)'
                                    : 'border-(--border-color-strong) bg-(--surface) hover:border-(--text)',
                            ].join(' ')}
                        >
                            <Sparkles className="w-4 h-4 text-(--text) shrink-0"/>
                            <span className="text-xs font-semibold text-(--text)">自定义 JD</span>
                        </button>
                    </div>
                )}
            </div>

            {/* 自定义 JD 解析区 */}
            {config.isCustomSkill && (
                <div
                    className="rounded-md bg-(--surface-sunken) border border-(--border) p-4 space-y-3">
                    <Textarea
                        value={config.customJdText}
                        onChange={(e) => config.setCustomJdText(e.target.value)}
                        placeholder="粘贴目标岗位描述（JD），至少 50 字..."
                        rows={4}
                    />
                    <div className="flex flex-wrap items-center justify-between gap-2">
                        <Button
                            size="sm"
                            loading={config.parsingJd}
                            disabled={!config.customJdText}
                            onClick={() => void config.handleParseJd()}
                        >
                            <Sparkles className="w-3.5 h-3.5"/>
                            解析考察维度
                        </Button>
                        {config.jdNeedsReparse && (
                            <span className="text-xs text-(--warning)">JD 已修改，请重新解析</span>
                        )}
                    </div>
                    {config.customCategories.length > 0 && (
                        <div className="flex flex-wrap gap-1.5">
                            {config.customCategories.map((cat, idx) => (
                                <Badge key={idx} variant="ai">
                                    {cat.label} ({cat.priority})
                                </Badge>
                            ))}
                        </div>
                    )}
                </div>
            )}

            {/* 难度 */}
            <div className="space-y-2">
                <span className="text-xs font-medium text-(--text-muted)">考察难度</span>
                <div className="grid grid-cols-3 gap-2">
                    {DIFFICULTY_OPTIONS.map((opt) => {
                        const selected = config.difficulty === opt.value;
                        return (
                            <button
                                key={opt.value}
                                type="button"
                                aria-pressed={selected}
                                onClick={() => config.setDifficulty(opt.value)}
                                className={[
                                    'py-2.5 px-3 rounded-md border text-center transition-colors cursor-pointer',
                                    selected
                                        ? 'border-(--text) bg-(--surface-sunken)'
                                        : 'border-(--border) bg-(--surface) hover:border-(--text-muted)',
                                ].join(' ')}
                            >
                                <p className="text-sm font-semibold text-(--text)">{opt.label}</p>
                                <p className="text-[11px] text-(--text-muted)">{opt.desc}</p>
                            </button>
                        );
                    })}
                </div>
            </div>

            {/* 更多选项折叠区 */}
            <div className="space-y-3">
                <button
                    type="button"
                    onClick={() => config.setShowMore(!config.showMore)}
                    className="w-full flex items-center gap-2 text-xs font-medium text-(--text-muted) hover:text-(--text) cursor-pointer"
                >
                    {config.showMore ? <ChevronUp className="w-3.5 h-3.5"/> : <ChevronDown className="w-3.5 h-3.5"/>}
                    <span>更多选项（简历 / 题量 / AI 供应商）</span>
                    <span className="flex-1 h-px bg-(--border)"/>
                </button>

                {config.showMore && (
                    <div
                        className="rounded-md bg-(--surface-sunken) border border-(--border) p-4 space-y-4">
                        <div>
                            <label className="block text-xs font-medium text-(--text-subtle) mb-1.5">
                                关联简历（可选）
                            </label>
                            <Select
                                value={config.resumeId || ''}
                                onChange={(e) => config.setResumeId(e.target.value ? parseInt(e.target.value, 10) : undefined)}
                            >
                                <option value="">不使用简历（通用提问）</option>
                                {config.resumes.map((r) => (
                                    <option key={r.id} value={r.id}>
                                        {r.filename}
                                    </option>
                                ))}
                            </Select>
                        </div>

                        {config.mode === 'text' ? (
                            <div>
                                <span
                                    className="block text-xs font-medium text-(--text-subtle) mb-1.5">题目数量</span>
                                <div className="grid grid-cols-4 gap-2">
                                    {[6, 8, 10, 12].map((n) => (
                                        <button
                                            key={n}
                                            type="button"
                                            onClick={() => config.setQuestionCount(n)}
                                            className={[
                                                'h-9 rounded-sm text-xs font-semibold border transition-colors cursor-pointer',
                                                config.questionCount === n
                                                    ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                                    : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text)',
                                            ].join(' ')}
                                        >
                                            {n} 题
                                        </button>
                                    ))}
                                </div>
                            </div>
                        ) : (
                            <div>
                                <div className="flex items-center justify-between mb-2">
                                    <span className="text-xs font-medium text-(--text-subtle)">计划时长</span>
                                    <span className="text-sm font-mono font-semibold tabular-nums text-(--text)">
                                        {config.plannedDuration} min
                                    </span>
                                </div>
                                <input
                                    type="range"
                                    min="15"
                                    max="60"
                                    step="5"
                                    value={config.plannedDuration}
                                    onChange={(e) => config.setPlannedDuration(parseInt(e.target.value, 10))}
                                    className="w-full accent-(--text) cursor-pointer"
                                />
                            </div>
                        )}

                        <AiProviderSelect value={config.aiProvider} onChange={config.setAiProvider}/>
                    </div>
                )}
            </div>
        </div>
    );
}
