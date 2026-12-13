import {useCallback, useEffect, useMemo, useState} from 'react';
import {Link, useNavigate} from 'react-router-dom';
import {AnimatePresence, motion} from 'framer-motion';
import {
    AlertCircle,
    ArrowRight,
    BookOpen,
    Check,
    CheckCircle2,
    Clock,
    Cpu,
    FileStack,
    FileText,
    History,
    Layers,
    Mic,
    Play,
    Radio,
    RefreshCw,
    Sparkles,
    Upload,
} from 'lucide-react';
import {interviewApi, type TextSessionMeta} from '../api/interview';
import type {SkillDTO} from '../api/skill';
import {type SessionMeta, voiceInterviewApi} from '../api/voiceInterview';
import {AiProviderSelect} from '../components/AiProviderSelect';
import {Badge, Button, Card, Select, Textarea} from '../components/ui';
import {ROUTES} from '../constants/routes';
import {
    CUSTOM_SKILL_ID,
    type Difficulty,
    DIFFICULTY_OPTIONS,
    type InterviewMode,
    MIN_JD_LENGTH,
    useInterviewConfig,
} from '../hooks/useInterviewConfig';
import {formatDateTime} from '../utils/date';
import {getScoreTextColor, getScoreTierLabel} from '../utils/score';
import {getSkillIcon} from '../utils/skillIcons';
import {
    buildHubInterviewSummary,
    estimateTextDurationMinutes,
    getEnabledVoiceStageLabels,
    type HubInterviewItem,
    isResumableTextSession,
    isResumableVoiceSession,
    resolveHubInterviewDestination,
    type VoiceStageOptions,
} from './interviewHub';

type RecentFilter = 'all' | 'text' | 'voice';

const DIFFICULTY_DETAIL: Record<Difficulty, string> = {
    junior: '聚焦基础原理、常见八股与代码规范',
    mid: '侧重工程实战、排查调优与业务场景',
    senior: '深入架构权衡、高并发治理与方案设计',
};

const TEXT_QUESTION_COUNTS = [6, 8, 10, 12] as const;
const VOICE_DURATION_PRESETS = [15, 30, 45, 60] as const;

const VOICE_STAGE_ITEMS: Array<{
    key: keyof VoiceStageOptions;
    label: string;
    desc: string;
}> = [
    {key: 'techEnabled', label: '技术考察', desc: '核心八股与底层原理追问'},
    {key: 'projectEnabled', label: '项目深挖', desc: '架构细节与难点复盘'},
    {key: 'hrEnabled', label: 'HR / 反问', desc: '软素质与职业规划沟通'},
];

export default function InterviewHubPage() {
    const navigate = useNavigate();
    const config = useInterviewConfig({autoLoad: false});

    const [voiceStages, setVoiceStages] = useState<VoiceStageOptions>({
        techEnabled: true,
        projectEnabled: true,
        hrEnabled: true,
    });
    const [textSessions, setTextSessions] = useState<TextSessionMeta[]>([]);
    const [voiceSessions, setVoiceSessions] = useState<SessionMeta[]>([]);
    const [loadingRecent, setLoadingRecent] = useState(true);
    const [recentFilter, setRecentFilter] = useState<RecentFilter>('all');

    const loadRecentInterviews = useCallback(async () => {
        setLoadingRecent(true);
        try {
            const [texts, voices] = await Promise.all([
                interviewApi.listSessions().catch(() => [] as TextSessionMeta[]),
                voiceInterviewApi.getAllSessions().catch(() => [] as SessionMeta[]),
            ]);
            setTextSessions(texts);
            setVoiceSessions(voices);
        } finally {
            setLoadingRecent(false);
        }
    }, []);

    useEffect(() => {
        void Promise.all([config.loadSkills(), config.loadResumes(), loadRecentInterviews()]);
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, []);

    const summary = useMemo(
        () =>
            buildHubInterviewSummary({
                textSessions,
                voiceSessions,
                skills: config.skills,
            }),
        [textSessions, voiceSessions, config.skills]
    );

    const filteredRecentItems = useMemo(() => {
        const list =
            recentFilter === 'all'
                ? summary.recentItems
                : summary.recentItems.filter((item) => item.type === recentFilter);
        return list.slice(0, 6);
    }, [summary.recentItems, recentFilter]);

    const selectedResume = useMemo(
        () => config.resumes.find((r) => r.id === config.resumeId),
        [config.resumes, config.resumeId]
    );

    const selectedDifficulty =
        DIFFICULTY_OPTIONS.find((d) => d.value === config.difficulty) ?? DIFFICULTY_OPTIONS[1];

    const enabledVoiceStages = useMemo(
        () => getEnabledVoiceStageLabels(voiceStages),
        [voiceStages]
    );

    const toggleVoiceStage = (key: keyof VoiceStageOptions) => {
        setVoiceStages((prev) => ({...prev, [key]: !prev[key]}));
    };

    const handleStart = () => {
        if (config.isCustomStartDisabled) return;
        const skillName = config.selectedSkill?.name || '自定义 JD';

        if (config.mode === 'text') {
            navigate(ROUTES.interviewCreate(crypto.randomUUID()), {
                state: {
                    resumeId: config.resumeId,
                    interviewConfig: {
                        skillId: config.skillId,
                        skillName,
                        difficulty: config.difficulty,
                        questionCount: config.questionCount,
                        aiProvider: config.aiProvider || undefined,
                        jdText: config.isCustomSkill ? config.parsedCustomJdText : undefined,
                        customCategories: config.isCustomSkill ? config.customCategories : undefined,
                    },
                },
            });
            return;
        }

        const params = new URLSearchParams({
            skillId: config.skillId,
            difficulty: config.difficulty,
        });
        navigate(`/voice-interview?${params.toString()}`, {
            state: {
                voiceConfig: {
                    skillId: config.skillId,
                    difficulty: config.difficulty,
                    techEnabled: voiceStages.techEnabled,
                    projectEnabled: voiceStages.projectEnabled,
                    hrEnabled: voiceStages.hrEnabled,
                    plannedDuration: config.plannedDuration,
                    resumeId: config.resumeId,
                    aiProvider: config.aiProvider || undefined,
                },
            },
        });
    };

    const handleOpenRecentItem = (item: HubInterviewItem) => {
        const dest = resolveHubInterviewDestination(item);
        navigate(dest.path, dest.state ? {state: dest.state} : undefined);
    };

    const activeSkill: SkillDTO | undefined = config.selectedSkill;
    const activeCategories = config.isCustomSkill
        ? config.customCategories
        : activeSkill?.categories ?? [];

    const jdCharCount = config.customJdText.trim().length;

    return (
        <div className="space-y-6 pb-6">
            {/* ==================== 1. 顶部标题与快捷导航 ==================== */}
            <header className="flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
                <div className="space-y-1.5">
                    <div className="flex flex-wrap items-center gap-2.5">
                        <h1 className="text-2xl sm:text-[28px] font-bold tracking-tight text-(--text)">
                            模拟面试
                        </h1>
                        <Badge variant="ai">
                            <Sparkles className="w-3 h-3"/>
                            <span>AI 1v1 实战演练</span>
                        </Badge>
                    </div>
                    <p className="text-sm text-(--text-subtle) max-w-2xl leading-relaxed">
                        自由切换文字深度追问与实时双向语音面试，按目标岗位 Skill、自定义 JD 与个人简历定制专属考纲。
                    </p>
                </div>

                <div className="flex flex-wrap items-center gap-2 shrink-0">
                    <Link to="/knowledgebase-interview">
                        <Button variant="secondary" size="sm">
                            <BookOpen className="w-3.5 h-3.5"/>
                            <span>知识库专项面试</span>
                        </Button>
                    </Link>
                    <Link to="/interviews">
                        <Button variant="ghost" size="sm">
                            <History className="w-3.5 h-3.5"/>
                            <span>面试复盘</span>
                        </Button>
                    </Link>
                </div>
            </header>

            {/* ==================== 2. 断点续答横幅 ==================== */}
            {!loadingRecent && summary.resumableItem && (
                <motion.div
                    initial={{opacity: 0, y: 8}}
                    animate={{opacity: 1, y: 0}}
                    transition={{duration: 0.24}}
                    className="rounded-[20px] p-4 sm:p-5 border border-(--border) flex flex-col sm:flex-row sm:items-center justify-between gap-4"
                    style={{background: 'var(--gradient-ai-subtle)'}}
                >
                    <div className="flex items-start sm:items-center gap-3.5 min-w-0">
                        <span
                            className="w-10 h-10 rounded-xl text-white inline-flex items-center justify-center shrink-0 shadow-xs"
                            style={{background: 'var(--gradient-ai)'}}
                        >
                            <Play className="w-4 h-4 fill-current"/>
                        </span>
                        <div className="min-w-0">
                            <div className="flex flex-wrap items-center gap-2">
                                <span className="text-sm font-semibold text-(--text)">
                                    有 1 场未完成的{summary.resumableItem.type === 'voice' ? '语音' : '文字'}模拟面试
                                </span>
                                <Badge variant="ai">断点续答</Badge>
                            </div>
                            <p className="text-xs text-(--text-subtle) mt-0.5 truncate">
                                {summary.resumableItem.title}
                                {summary.resumableItem.totalQuestions
                                    ? ` · 共 ${summary.resumableItem.totalQuestions} 题`
                                    : ''}
                                {' · '}
                                {formatDateTime(summary.resumableItem.createdAt)}
                            </p>
                        </div>
                    </div>

                    <Button
                        variant="primary"
                        size="sm"
                        onClick={() => handleOpenRecentItem(summary.resumableItem!)}
                        className="shrink-0"
                    >
                        <span>继续作答</span>
                        <ArrowRight className="w-3.5 h-3.5"/>
                    </Button>
                </motion.div>
            )}

            {/* ==================== 3. 主工作区：12 列双栏 Studio ==================== */}
            <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
                {/* ---------- 左主栏（8 列）：4 步配置画布 ---------- */}
                <div className="lg:col-span-8 space-y-5">
                    {/* STEP 01: 面试模式 */}
                    <Card className="space-y-4">
                        <div className="flex items-center justify-between gap-2">
                            <div className="flex items-center gap-2.5">
                                <span
                                    className="w-6 h-6 rounded-full bg-(--surface-sunken) border border-(--border) font-mono text-[11px] font-bold text-(--text) inline-flex items-center justify-center">
                                    01
                                </span>
                                <h2 className="text-sm font-semibold text-(--text)">选择面试模式</h2>
                            </div>
                            <span className="text-xs text-(--text-muted)">支持随时切换练习形式</span>
                        </div>

                        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                            {(
                                [
                                    {
                                        value: 'text' as InterviewMode,
                                        label: '文字模拟面试',
                                        badge: '推荐日常打磨',
                                        badgeVariant: 'success' as const,
                                        desc: '结构化逐题作答与多轮智能追问，支持答案暂存、断点续答与历史题目去重。',
                                        tags: ['多轮追问', '断点续答', '逐题参考答案'],
                                        icon: FileText,
                                    },
                                    {
                                        value: 'voice' as InterviewMode,
                                        label: '实时语音面试',
                                        badge: '全真临场体验',
                                        badgeVariant: 'ai' as const,
                                        desc: 'WebSocket 双向语音交互，服务端 VAD 自动断句、实时字幕与四阶段节奏推进。',
                                        tags: ['实时 ASR/TTS', 'VAD 断句', '阶段可定制'],
                                        icon: Mic,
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
                                            'relative rounded-2xl p-4 text-left border transition-all cursor-pointer flex flex-col justify-between gap-3.5',
                                            selected
                                                ? 'border-(--text) bg-(--surface-sunken)/60 shadow-xs'
                                                : 'border-(--border) bg-(--surface) hover:border-(--border-color-strong)',
                                        ].join(' ')}
                                    >
                                        <div className="space-y-2.5">
                                            <div className="flex items-start justify-between gap-2">
                                                <span
                                                    className={[
                                                        'w-9 h-9 rounded-xl inline-flex items-center justify-center shrink-0 transition-colors',
                                                        selected
                                                            ? opt.value === 'voice'
                                                                ? 'text-white'
                                                                : 'bg-(--primary) text-(--on-primary)'
                                                            : 'bg-(--surface-sunken) text-(--text-subtle) border border-(--border)',
                                                    ].join(' ')}
                                                    style={
                                                        selected && opt.value === 'voice'
                                                            ? {background: 'var(--gradient-ai)'}
                                                            : undefined
                                                    }
                                                >
                                                    <Icon className="w-4 h-4"/>
                                                </span>

                                                <div className="flex items-center gap-1.5">
                                                    <Badge variant={opt.badgeVariant}>{opt.badge}</Badge>
                                                    {selected && (
                                                        <span
                                                            className="w-5 h-5 rounded-full bg-(--primary) text-(--on-primary) inline-flex items-center justify-center">
                                                            <Check className="w-3 h-3"/>
                                                        </span>
                                                    )}
                                                </div>
                                            </div>

                                            <div>
                                                <div className="text-sm font-bold text-(--text)">
                                                    {opt.label}
                                                </div>
                                                <p className="text-xs text-(--text-subtle) leading-relaxed mt-1">
                                                    {opt.desc}
                                                </p>
                                            </div>
                                        </div>

                                        <div
                                            className="flex flex-wrap gap-1.5 pt-2 border-t border-(--border-color-subtle)">
                                            {opt.tags.map((tag) => (
                                                <span
                                                    key={tag}
                                                    className="px-2 py-0.5 rounded-full text-[11px] bg-(--surface) border border-(--border) text-(--text-muted)"
                                                >
                                                    {tag}
                                                </span>
                                            ))}
                                        </div>
                                    </button>
                                );
                            })}
                        </div>
                    </Card>

                    {/* STEP 02: 面试方向与自定义 JD */}
                    <Card className="space-y-4">
                        <div className="flex flex-wrap items-center justify-between gap-2">
                            <div className="flex items-center gap-2.5">
                                <span
                                    className="w-6 h-6 rounded-full bg-(--surface-sunken) border border-(--border) font-mono text-[11px] font-bold text-(--text) inline-flex items-center justify-center">
                                    02
                                </span>
                                <h2 className="text-sm font-semibold text-(--text)">
                                    目标岗位方向 / 自定义 JD
                                </h2>
                            </div>
                            <span className="text-xs font-mono text-(--text-muted)">
                                {config.skills.length} 个预设方向 + JD 解析
                            </span>
                        </div>

                        {config.loadingSkills ? (
                            <div className="grid grid-cols-2 sm:grid-cols-3 gap-2.5">
                                {[1, 2, 3, 4, 5, 6].map((i) => (
                                    <div
                                        key={i}
                                        className="h-16 rounded-xl bg-(--skeleton-bg) animate-pulse"
                                    />
                                ))}
                            </div>
                        ) : (
                            <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-3 gap-2.5">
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
                                                'flex items-start gap-2.5 p-3 rounded-xl text-left transition-all cursor-pointer border',
                                                selected
                                                    ? 'border-(--text) bg-(--surface-sunken)/70 shadow-xs'
                                                    : 'border-(--border) bg-(--surface) hover:border-(--border-color-strong)',
                                            ].join(' ')}
                                        >
                                            <span
                                                className={[
                                                    'w-8 h-8 rounded-lg inline-flex items-center justify-center shrink-0 mt-0.5',
                                                    selected
                                                        ? 'bg-(--primary) text-(--on-primary)'
                                                        : 'bg-(--surface-sunken) text-(--text-subtle) border border-(--border)',
                                                ].join(' ')}
                                            >
                                                {IconComponent ? (
                                                    <IconComponent className="w-4 h-4"/>
                                                ) : (
                                                    <span className="text-sm">{skill.display?.icon || '📋'}</span>
                                                )}
                                            </span>
                                            <div className="min-w-0 flex-1">
                                                <div className="flex items-center justify-between gap-1">
                                                    <p className="text-xs font-semibold text-(--text) truncate">
                                                        {skill.name}
                                                    </p>
                                                    {selected && (
                                                        <CheckCircle2 className="w-3.5 h-3.5 text-(--text) shrink-0"/>
                                                    )}
                                                </div>
                                                <p className="text-[11px] text-(--text-muted) line-clamp-1 mt-0.5">
                                                    {skill.description || '专项技术与项目考察'}
                                                </p>
                                            </div>
                                        </button>
                                    );
                                })}

                                {/* 自定义 JD 入口卡 */}
                                <button
                                    type="button"
                                    aria-pressed={config.isCustomSkill}
                                    onClick={() => config.setSkillId(CUSTOM_SKILL_ID)}
                                    className={[
                                        'flex items-start gap-2.5 p-3 rounded-xl text-left transition-all cursor-pointer border border-dashed',
                                        config.isCustomSkill
                                            ? 'border-(--text) bg-(--surface-sunken)/70 shadow-xs'
                                            : 'border-(--border-color-strong) bg-(--surface) hover:border-(--text)',
                                    ].join(' ')}
                                >
                                    <span
                                        className="w-8 h-8 rounded-lg inline-flex items-center justify-center shrink-0 mt-0.5 text-white"
                                        style={{background: 'var(--gradient-ai)'}}
                                    >
                                        <Sparkles className="w-4 h-4"/>
                                    </span>
                                    <div className="min-w-0 flex-1">
                                        <div className="flex items-center justify-between gap-1">
                                            <p className="text-xs font-semibold text-(--text)">自定义 JD 定制</p>
                                            {config.isCustomSkill && (
                                                <CheckCircle2 className="w-3.5 h-3.5 text-(--text) shrink-0"/>
                                            )}
                                        </div>
                                        <p className="text-[11px] text-(--text-muted) line-clamp-1 mt-0.5">
                                            粘贴招聘 JD 自动提炼考纲
                                        </p>
                                    </div>
                                </button>
                            </div>
                        )}

                        {/* 预设 Skill 的考察维度预览 OR 自定义 JD 解析面板 */}
                        <AnimatePresence mode="wait">
                            {config.isCustomSkill ? (
                                <motion.div
                                    key="custom-jd-panel"
                                    initial={{opacity: 0, y: 6}}
                                    animate={{opacity: 1, y: 0}}
                                    exit={{opacity: 0, y: -4}}
                                    transition={{duration: 0.2}}
                                    className="rounded-2xl bg-(--surface-sunken)/65 border border-(--border) p-4 space-y-3"
                                >
                                    <div className="flex flex-wrap items-center justify-between gap-2">
                                        <span className="text-xs font-semibold text-(--text)">
                                            粘贴目标岗位 JD 文本
                                        </span>
                                        <span
                                            className={`text-[11px] font-mono tabular-nums ${
                                                jdCharCount >= MIN_JD_LENGTH
                                                    ? 'text-(--success)'
                                                    : 'text-(--text-muted)'
                                            }`}
                                        >
                                            {jdCharCount} / {MIN_JD_LENGTH} 字起
                                        </span>
                                    </div>

                                    <Textarea
                                        value={config.customJdText}
                                        onChange={(e) => config.setCustomJdText(e.target.value)}
                                        placeholder="将招聘网站的岗位职责与任职要求粘贴至此处，AI 将自动提炼核心考察分类与权重..."
                                        rows={4}
                                    />

                                    <div className="flex flex-wrap items-center justify-between gap-2">
                                        <Button
                                            size="sm"
                                            variant="primary"
                                            loading={config.parsingJd}
                                            disabled={!config.customJdText.trim()}
                                            onClick={() => void config.handleParseJd()}
                                        >
                                            {!config.parsingJd && <Sparkles className="w-3.5 h-3.5"/>}
                                            <span>AI 解析考察维度</span>
                                        </Button>

                                        {config.jdNeedsReparse && (
                                            <span className="inline-flex items-center gap-1 text-xs text-(--warning)">
                                                <AlertCircle className="w-3.5 h-3.5"/>
                                                JD 已更新，请重新解析后开始
                                            </span>
                                        )}
                                    </div>

                                    {config.customCategories.length > 0 && (
                                        <div className="pt-2 border-t border-(--border) space-y-2">
                                            <div className="text-[11px] font-medium text-(--text-muted)">
                                                已提炼 {config.customCategories.length} 个考察维度
                                            </div>
                                            <div className="flex flex-wrap gap-1.5">
                                                {config.customCategories.map((cat, idx) => (
                                                    <Badge key={idx} variant="ai">
                                                        {cat.label}
                                                        {cat.priority === 'CORE' ? ' · 核心' : ''}
                                                    </Badge>
                                                ))}
                                            </div>
                                        </div>
                                    )}
                                </motion.div>
                            ) : activeSkill && activeSkill.categories?.length > 0 ? (
                                <motion.div
                                    key={activeSkill.id}
                                    initial={{opacity: 0, y: 4}}
                                    animate={{opacity: 1, y: 0}}
                                    exit={{opacity: 0, y: -4}}
                                    transition={{duration: 0.18}}
                                    className="rounded-2xl bg-(--surface-sunken)/50 border border-(--border) p-4 space-y-2.5"
                                >
                                    <div className="flex flex-wrap items-center justify-between gap-2">
                                        <span
                                            className="inline-flex items-center gap-1.5 text-xs font-semibold text-(--text)">
                                            <Layers className="w-3.5 h-3.5 text-(--text-muted)"/>
                                            <span>「{activeSkill.name}」核心考察维度</span>
                                        </span>
                                        <span className="text-[11px] font-mono text-(--text-muted)">
                                            覆盖 {activeSkill.categories.length} 个模块
                                        </span>
                                    </div>
                                    <div className="flex flex-wrap gap-1.5">
                                        {activeSkill.categories.map((cat) => (
                                            <Badge
                                                key={cat.key}
                                                variant={cat.priority === 'CORE' ? 'ai' : 'neutral'}
                                            >
                                                {cat.label}
                                            </Badge>
                                        ))}
                                    </div>
                                </motion.div>
                            ) : null}
                        </AnimatePresence>
                    </Card>

                    {/* STEP 03: 难度与节奏配置 */}
                    <Card className="space-y-5">
                        <div className="flex items-center justify-between gap-2">
                            <div className="flex items-center gap-2.5">
                                <span
                                    className="w-6 h-6 rounded-full bg-(--surface-sunken) border border-(--border) font-mono text-[11px] font-bold text-(--text) inline-flex items-center justify-center">
                                    03
                                </span>
                                <h2 className="text-sm font-semibold text-(--text)">
                                    考察难度与{config.mode === 'text' ? '题量' : '时长阶段'}配置
                                </h2>
                            </div>
                        </div>

                        {/* 考察难度 */}
                        <div className="space-y-2">
                            <span className="text-xs font-medium text-(--text-muted)">岗位职级与难度</span>
                            <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
                                {DIFFICULTY_OPTIONS.map((opt) => {
                                    const selected = config.difficulty === opt.value;
                                    return (
                                        <button
                                            key={opt.value}
                                            type="button"
                                            aria-pressed={selected}
                                            onClick={() => config.setDifficulty(opt.value)}
                                            className={[
                                                'p-3.5 rounded-xl border text-left transition-all cursor-pointer space-y-1',
                                                selected
                                                    ? 'border-(--text) bg-(--surface-sunken)/70 shadow-xs'
                                                    : 'border-(--border) bg-(--surface) hover:border-(--border-color-strong)',
                                            ].join(' ')}
                                        >
                                            <div className="flex items-center justify-between gap-2">
                                                <span className="text-sm font-bold text-(--text)">
                                                    {opt.label}
                                                </span>
                                                <span className="text-[11px] font-mono text-(--text-muted)">
                                                    {opt.desc}
                                                </span>
                                            </div>
                                            <p className="text-[11px] text-(--text-subtle) leading-relaxed">
                                                {DIFFICULTY_DETAIL[opt.value]}
                                            </p>
                                        </button>
                                    );
                                })}
                            </div>
                        </div>

                        {/* 模式专属：题量 OR 语音时长 + 阶段 */}
                        {config.mode === 'text' ? (
                            <div className="space-y-2.5 pt-2 border-t border-(--border-color-subtle)">
                                <div className="flex items-center justify-between">
                                    <span className="text-xs font-medium text-(--text-muted)">
                                        主问题数量
                                    </span>
                                    <span className="text-xs font-mono text-(--text-subtle)">
                                        预计用时 {estimateTextDurationMinutes(config.questionCount)}
                                    </span>
                                </div>
                                <div className="grid grid-cols-4 gap-2.5">
                                    {TEXT_QUESTION_COUNTS.map((count) => {
                                        const active = config.questionCount === count;
                                        return (
                                            <button
                                                key={count}
                                                type="button"
                                                aria-pressed={active}
                                                onClick={() => config.setQuestionCount(count)}
                                                className={[
                                                    'h-11 rounded-xl text-sm font-mono font-semibold border transition-all cursor-pointer',
                                                    active
                                                        ? 'bg-(--primary) text-(--on-primary) border-(--primary) shadow-xs'
                                                        : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text) hover:border-(--border-color-strong)',
                                                ].join(' ')}
                                            >
                                                {count} 题
                                            </button>
                                        );
                                    })}
                                </div>
                            </div>
                        ) : (
                            <div className="space-y-4 pt-2 border-t border-(--border-color-subtle)">
                                {/* 计划时长 */}
                                <div className="space-y-2.5">
                                    <div className="flex items-center justify-between">
                                        <span className="text-xs font-medium text-(--text-muted)">
                                            计划语音时长
                                        </span>
                                        <span className="text-sm font-mono font-bold tabular-nums text-(--text)">
                                            {config.plannedDuration} 分钟
                                        </span>
                                    </div>
                                    <div className="grid grid-cols-4 gap-2">
                                        {VOICE_DURATION_PRESETS.map((mins) => {
                                            const active = config.plannedDuration === mins;
                                            return (
                                                <button
                                                    key={mins}
                                                    type="button"
                                                    onClick={() => config.setPlannedDuration(mins)}
                                                    className={[
                                                        'h-9 rounded-xl text-xs font-mono font-semibold border transition-colors cursor-pointer',
                                                        active
                                                            ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                                            : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text)',
                                                    ].join(' ')}
                                                >
                                                    {mins} min
                                                </button>
                                            );
                                        })}
                                    </div>
                                    <input
                                        type="range"
                                        min="15"
                                        max="60"
                                        step="5"
                                        aria-label="计划语音时长"
                                        value={config.plannedDuration}
                                        onChange={(e) =>
                                            config.setPlannedDuration(parseInt(e.target.value, 10))
                                        }
                                        className="w-full accent-(--text) cursor-pointer"
                                    />
                                </div>

                                {/* 语音面试阶段定制 */}
                                <div className="space-y-2">
                                    <div className="flex items-center justify-between">
                                        <span className="text-xs font-medium text-(--text-muted)">
                                            面试流程阶段（点击可按需启停）
                                        </span>
                                        <span className="text-[11px] font-mono text-(--text-muted)">
                                            已启用 {enabledVoiceStages.length} / 4 阶段
                                        </span>
                                    </div>
                                    <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                                        {/* 固定阶段：自我介绍 */}
                                        <div
                                            className="px-3.5 py-2.5 rounded-xl bg-(--surface-sunken)/55 border border-(--border) flex items-center justify-between gap-2 opacity-85">
                                            <div>
                                                <div className="text-xs font-semibold text-(--text)">
                                                    自我介绍
                                                </div>
                                                <div className="text-[11px] text-(--text-muted)">
                                                    开场破冰与背景同步
                                                </div>
                                            </div>
                                            <Badge variant="neutral">默认开启</Badge>
                                        </div>

                                        {VOICE_STAGE_ITEMS.map((stage) => {
                                            const enabled = voiceStages[stage.key];
                                            return (
                                                <button
                                                    key={stage.key}
                                                    type="button"
                                                    aria-pressed={enabled}
                                                    onClick={() => toggleVoiceStage(stage.key)}
                                                    className={[
                                                        'px-3.5 py-2.5 rounded-xl border text-left flex items-center justify-between gap-2 transition-all cursor-pointer',
                                                        enabled
                                                            ? 'border-(--text) bg-(--surface-sunken)/65'
                                                            : 'border-(--border) bg-(--surface) opacity-65 hover:opacity-100',
                                                    ].join(' ')}
                                                >
                                                    <div className="min-w-0">
                                                        <div className="text-xs font-semibold text-(--text)">
                                                            {stage.label}
                                                        </div>
                                                        <div className="text-[11px] text-(--text-muted) truncate">
                                                            {stage.desc}
                                                        </div>
                                                    </div>
                                                    <span
                                                        className={[
                                                            'w-5 h-5 rounded-full inline-flex items-center justify-center shrink-0 border transition-colors',
                                                            enabled
                                                                ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                                                : 'border-(--border-color-strong) text-transparent',
                                                        ].join(' ')}
                                                    >
                                                        <Check className="w-3 h-3"/>
                                                    </span>
                                                </button>
                                            );
                                        })}
                                    </div>
                                </div>
                            </div>
                        )}
                    </Card>

                    {/* STEP 04: 关联简历与 AI 模型偏好 */}
                    <Card className="space-y-4">
                        <div className="flex items-center justify-between gap-2">
                            <div className="flex items-center gap-2.5">
                                <span
                                    className="w-6 h-6 rounded-full bg-(--surface-sunken) border border-(--border) font-mono text-[11px] font-bold text-(--text) inline-flex items-center justify-center">
                                    04
                                </span>
                                <h2 className="text-sm font-semibold text-(--text)">
                                    绑定个人简历 & AI 模型偏好
                                </h2>
                            </div>
                            <span className="text-xs text-(--text-muted)">可选增强项</span>
                        </div>

                        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                            <div className="space-y-1.5">
                                <div className="flex items-center justify-between gap-2">
                                    <label
                                        htmlFor="hub-resume-select"
                                        className="text-xs font-medium text-(--text-subtle)"
                                    >
                                        关联简历（深挖个人项目经历）
                                    </label>
                                    {config.resumes.length === 0 && (
                                        <Link
                                            to={ROUTES.resumeUpload}
                                            className="inline-flex items-center gap-1 text-[11px] font-medium text-(--text) hover:opacity-75"
                                        >
                                            <Upload className="w-3 h-3"/>
                                            <span>去上传</span>
                                        </Link>
                                    )}
                                </div>
                                <Select
                                    id="hub-resume-select"
                                    value={config.resumeId || ''}
                                    onChange={(e) =>
                                        config.setResumeId(
                                            e.target.value ? parseInt(e.target.value, 10) : undefined
                                        )
                                    }
                                >
                                    <option value="">不绑定简历（按方向通用提问）</option>
                                    {config.resumes.map((r) => (
                                        <option key={r.id} value={r.id}>
                                            {r.filename}
                                            {typeof r.latestScore === 'number'
                                                ? `（诊断 ${r.latestScore} 分）`
                                                : ''}
                                        </option>
                                    ))}
                                </Select>
                                {selectedResume && (
                                    <p className="text-[11px] text-(--success) flex items-center gap-1 pt-0.5">
                                        <CheckCircle2 className="w-3.5 h-3.5 shrink-0"/>
                                        <span className="truncate">
                                            将结合「{selectedResume.filename}」
                                            {typeof selectedResume.latestScore === 'number'
                                                ? `（${selectedResume.latestScore}分 · ${getScoreTierLabel(selectedResume.latestScore)}）`
                                                : ''}
                                            展开针对性项目追问
                                        </span>
                                    </p>
                                )}
                            </div>

                            <div>
                                <AiProviderSelect
                                    value={config.aiProvider}
                                    onChange={config.setAiProvider}
                                    label="AI 模型供应商覆盖（可选）"
                                />
                            </div>
                        </div>
                    </Card>
                </div>

                {/* ---------- 右副栏（4 列）：Sticky 实时面试简报发车台 ---------- */}
                <aside className="lg:col-span-4 lg:sticky lg:top-6 space-y-5">
                    <div
                        className="rounded-[22px] border border-(--border) bg-(--surface) shadow-(--shadow-md) overflow-hidden">
                        {/* 顶部 AI 虹彩指示线 */}
                        <div
                            aria-hidden="true"
                            className="h-0.75 w-full"
                            style={{background: 'var(--gradient-ai)'}}
                        />

                        <div className="p-5 sm:p-6 space-y-5">
                            <div className="flex items-center justify-between gap-2">
                                <div>
                                    <h2 className="text-base font-bold text-(--text)">本次面试简报</h2>
                                    <p className="text-xs text-(--text-muted) mt-0.5">
                                        实时同步左侧配置，确认后即刻开场
                                    </p>
                                </div>
                                <Badge variant={config.mode === 'voice' ? 'ai' : 'neutral'}>
                                    {config.mode === 'voice' ? (
                                        <>
                                            <Radio className="w-3 h-3"/>
                                            <span>实时语音</span>
                                        </>
                                    ) : (
                                        <>
                                            <FileText className="w-3 h-3"/>
                                            <span>文字模拟</span>
                                        </>
                                    )}
                                </Badge>
                            </div>

                            {/* 配置汇总列表 */}
                            <dl className="space-y-3 text-xs pt-3 border-t border-(--border-color-subtle)">
                                <div className="flex items-start justify-between gap-3">
                                    <dt className="text-(--text-muted) shrink-0">目标方向</dt>
                                    <dd className="font-semibold text-(--text) text-right truncate">
                                        {config.isCustomSkill
                                            ? '自定义 JD 定制'
                                            : activeSkill?.name || '加载中...'}
                                    </dd>
                                </div>

                                <div className="flex items-start justify-between gap-3">
                                    <dt className="text-(--text-muted) shrink-0">考察维度</dt>
                                    <dd className="font-mono text-(--text-subtle) text-right">
                                        {activeCategories.length > 0
                                            ? `${activeCategories.length} 个能力模块`
                                            : config.isCustomSkill
                                                ? '待解析 JD'
                                                : '方向默认题纲'}
                                    </dd>
                                </div>

                                <div className="flex items-start justify-between gap-3">
                                    <dt className="text-(--text-muted) shrink-0">考察难度</dt>
                                    <dd className="font-semibold text-(--text) text-right">
                                        {selectedDifficulty.label} · {selectedDifficulty.desc}
                                    </dd>
                                </div>

                                <div className="flex items-start justify-between gap-3">
                                    <dt className="text-(--text-muted) shrink-0">
                                        {config.mode === 'text' ? '题量 / 预计用时' : '计划时长'}
                                    </dt>
                                    <dd className="font-mono text-(--text) text-right">
                                        {config.mode === 'text'
                                            ? `${config.questionCount} 题 · ${estimateTextDurationMinutes(config.questionCount)}`
                                            : `${config.plannedDuration} 分钟`}
                                    </dd>
                                </div>

                                {config.mode === 'voice' && (
                                    <div className="space-y-1.5 pt-1">
                                        <dt className="text-(--text-muted)">启用阶段</dt>
                                        <dd className="flex flex-wrap items-center gap-1">
                                            {enabledVoiceStages.map((stage, idx) => (
                                                <span
                                                    key={stage}
                                                    className="inline-flex items-center gap-1"
                                                >
                                                    <span
                                                        className="px-2 py-0.5 rounded-full bg-(--surface-sunken) border border-(--border) text-[11px] font-medium text-(--text)">
                                                        {stage}
                                                    </span>
                                                    {idx < enabledVoiceStages.length - 1 && (
                                                        <span className="text-(--text-disabled)">→</span>
                                                    )}
                                                </span>
                                            ))}
                                        </dd>
                                    </div>
                                )}

                                <div className="flex items-start justify-between gap-3">
                                    <dt className="text-(--text-muted) shrink-0 inline-flex items-center gap-1">
                                        <FileStack className="w-3.5 h-3.5"/>
                                        <span>绑定简历</span>
                                    </dt>
                                    <dd className="text-(--text-subtle) text-right truncate max-w-45">
                                        {selectedResume ? selectedResume.filename : '通用提问'}
                                    </dd>
                                </div>

                                <div className="flex items-start justify-between gap-3">
                                    <dt className="text-(--text-muted) shrink-0 inline-flex items-center gap-1">
                                        <Cpu className="w-3.5 h-3.5"/>
                                        <span>AI 模型</span>
                                    </dt>
                                    <dd className="font-mono text-(--text-subtle) text-right truncate max-w-45">
                                        {config.aiProvider || '跟随默认偏好'}
                                    </dd>
                                </div>
                            </dl>

                            {/* 自定义 JD 未解析拦截说明 */}
                            {config.isCustomStartDisabled && (
                                <div
                                    className="px-3 py-2.5 rounded-xl bg-(--warning-soft) border border-(--warning)/25 text-(--warning) text-xs flex items-start gap-2">
                                    <AlertCircle className="w-4 h-4 shrink-0 mt-0.5"/>
                                    <span>
                                        {config.parsingJd
                                            ? '正在解析岗位 JD，请稍候...'
                                            : config.jdNeedsReparse
                                                ? 'JD 文本已变更，请先在步骤 02 重新解析维度。'
                                                : '请先在步骤 02 粘贴至少 50 字 JD 并点击「AI 解析考察维度」。'}
                                    </span>
                                </div>
                            )}

                            {/* 主启动按钮 */}
                            <Button
                                variant="ai"
                                size="lg"
                                fullWidth
                                disabled={config.isCustomStartDisabled}
                                onClick={handleStart}
                            >
                                {config.mode === 'voice' ? (
                                    <Mic className="w-4 h-4"/>
                                ) : (
                                    <Sparkles className="w-4 h-4"/>
                                )}
                                <span>
                                    {config.mode === 'text' ? '开始文字模拟面试' : '进入实时语音面试'}
                                </span>
                                <ArrowRight className="w-4 h-4"/>
                            </Button>

                            {/* 安心提示 */}
                            <div
                                className="pt-2 border-t border-(--border-color-subtle) text-[11px] text-(--text-muted) leading-relaxed flex items-start gap-2">
                                <Clock className="w-3.5 h-3.5 shrink-0 mt-0.5"/>
                                <span>
                                    {config.mode === 'text'
                                        ? '支持请求幂等创建与断点续答；交卷后异步生成逐题点评与 PDF 评估报告。'
                                        : '进入后请允许浏览器麦克风权限，支持服务端 VAD 自动断句、回声防护与手动提交。'}
                                </span>
                            </div>
                        </div>
                    </div>

                    {/* 练习统计微卡 */}
                    <Card className="space-y-3">
                        <div className="flex items-center justify-between">
                            <h3 className="text-xs font-semibold text-(--text)">我的演练概览</h3>
                            <Link
                                to="/interviews"
                                className="inline-flex items-center gap-1 text-xs text-(--text-muted) hover:text-(--text) transition-colors"
                            >
                                <span>进入复盘</span>
                                <ArrowRight className="w-3 h-3"/>
                            </Link>
                        </div>

                        {loadingRecent ? (
                            <div className="grid grid-cols-3 gap-2">
                                {[1, 2, 3].map((i) => (
                                    <div
                                        key={i}
                                        className="h-14 rounded-xl bg-(--skeleton-bg) animate-pulse"
                                    />
                                ))}
                            </div>
                        ) : (
                            <div className="grid grid-cols-3 gap-2">
                                <div className="rounded-xl p-3 bg-(--surface-sunken)/65 border border-(--border)">
                                    <div className="text-[11px] text-(--text-muted)">累计场次</div>
                                    <div className="text-lg font-bold font-mono tabular-nums text-(--text) mt-0.5">
                                        {summary.stats.totalCount}
                                    </div>
                                </div>
                                <div className="rounded-xl p-3 bg-(--surface-sunken)/65 border border-(--border)">
                                    <div className="text-[11px] text-(--text-muted)">文字 / 语音</div>
                                    <div className="text-lg font-bold font-mono tabular-nums text-(--text) mt-0.5">
                                        {summary.stats.textCount}
                                        <span className="text-xs font-normal text-(--text-muted) mx-0.5">
                                            /
                                        </span>
                                        {summary.stats.voiceCount}
                                    </div>
                                </div>
                                <div className="rounded-xl p-3 bg-(--surface-sunken)/65 border border-(--border)">
                                    <div className="text-[11px] text-(--text-muted)">评估均分</div>
                                    <div
                                        className={`text-lg font-bold font-mono tabular-nums mt-0.5 ${
                                            summary.stats.averageScore !== null
                                                ? getScoreTextColor(summary.stats.averageScore)
                                                : 'text-(--text)'
                                        }`}
                                    >
                                        {summary.stats.averageScore ?? '—'}
                                    </div>
                                </div>
                            </div>
                        )}
                    </Card>
                </aside>
            </div>

            {/* ==================== 4. 最近模拟面试记录 ==================== */}
            <Card padded={false} className="overflow-hidden">
                <div className="px-5 py-4 border-b border-(--border) flex flex-wrap items-center justify-between gap-3">
                    <div className="flex items-center gap-3">
                        <h2 className="text-sm font-semibold text-(--text)">最近模拟记录</h2>
                        <div
                            role="tablist"
                            aria-label="筛选最近面试类型"
                            className="inline-flex p-0.5 rounded-full bg-(--surface-sunken) border border-(--border)"
                        >
                            {(
                                [
                                    {id: 'all', label: '全部'},
                                    {id: 'text', label: '文字'},
                                    {id: 'voice', label: '语音'},
                                ] as const
                            ).map((tab) => {
                                const active = recentFilter === tab.id;
                                return (
                                    <button
                                        key={tab.id}
                                        type="button"
                                        role="tab"
                                        aria-selected={active}
                                        onClick={() => setRecentFilter(tab.id)}
                                        className={[
                                            'px-2.5 py-0.5 rounded-full text-xs font-medium transition-colors cursor-pointer',
                                            active
                                                ? 'bg-(--surface) text-(--text) shadow-xs'
                                                : 'text-(--text-muted) hover:text-(--text)',
                                        ].join(' ')}
                                    >
                                        {tab.label}
                                    </button>
                                );
                            })}
                        </div>
                    </div>

                    <Link
                        to="/interviews"
                        className="inline-flex items-center gap-1 text-xs font-medium text-(--text-subtle) hover:text-(--text) transition-colors"
                    >
                        <span>前往面试复盘</span>
                        <ArrowRight className="w-3.5 h-3.5"/>
                    </Link>
                </div>

                {loadingRecent ? (
                    <div className="p-5 space-y-2.5">
                        {[1, 2, 3].map((i) => (
                            <div
                                key={i}
                                className="h-14 rounded-xl bg-(--skeleton-bg) animate-pulse"
                            />
                        ))}
                    </div>
                ) : filteredRecentItems.length === 0 ? (
                    <div className="py-12 px-6 text-center space-y-2">
                        <p className="text-sm font-medium text-(--text)">暂无匹配的模拟面试记录</p>
                        <p className="text-xs text-(--text-muted)">
                            在上方选择目标方向与模式，点击右侧「开始模拟面试」开启你的实战练习
                        </p>
                    </div>
                ) : (
                    <div className="divide-y divide-(--border)">
                        {filteredRecentItems.map((item) => {
                            const resumable =
                                isResumableTextSession(item) || isResumableVoiceSession(item);
                            const isEvaluating =
                                item.evaluateStatus === 'PENDING'
                                || item.evaluateStatus === 'PROCESSING';
                            const isCompleted =
                                item.evaluateStatus === 'COMPLETED'
                                || item.status === 'EVALUATED'
                                || item.status === 'COMPLETED';

                            return (
                                <button
                                    key={item.id}
                                    type="button"
                                    onClick={() => handleOpenRecentItem(item)}
                                    className="w-full px-5 py-3.5 flex items-center justify-between gap-4 text-left hover:bg-(--state-hover-overlay) transition-colors cursor-pointer group"
                                >
                                    <div className="flex items-center gap-3 min-w-0">
                                        <span
                                            className="w-9 h-9 rounded-xl bg-(--surface-sunken) border border-(--border) flex items-center justify-center text-(--text-subtle) shrink-0">
                                            {item.type === 'text' ? (
                                                <FileText className="w-4 h-4"/>
                                            ) : (
                                                <Mic className="w-4 h-4"/>
                                            )}
                                        </span>
                                        <div className="min-w-0">
                                            <div className="flex items-center gap-2">
                                                <span className="text-sm font-medium text-(--text) truncate">
                                                    {item.title}
                                                </span>
                                                <Badge variant="neutral">
                                                    {item.type === 'text' ? '文字' : '语音'}
                                                </Badge>
                                            </div>
                                            <p className="text-xs font-mono text-(--text-muted) mt-0.5">
                                                {formatDateTime(item.createdAt)}
                                            </p>
                                        </div>
                                    </div>

                                    <div className="flex items-center gap-3 shrink-0">
                                        {resumable ? (
                                            <Badge variant="info">
                                                <Play className="w-3 h-3 fill-current"/>
                                                <span>继续作答</span>
                                            </Badge>
                                        ) : isEvaluating ? (
                                            <Badge variant="ai">
                                                <RefreshCw className="w-3 h-3 animate-spin"/>
                                                <span>评估中</span>
                                            </Badge>
                                        ) : isCompleted && item.overallScore != null ? (
                                            <span
                                                className={`text-sm font-mono font-bold tabular-nums ${getScoreTextColor(
                                                    item.overallScore
                                                )}`}
                                            >
                                                {item.overallScore} 分
                                            </span>
                                        ) : isCompleted ? (
                                            <Badge variant="success">已完成</Badge>
                                        ) : (
                                            <Badge variant="neutral">{item.status}</Badge>
                                        )}
                                        <ArrowRight
                                            className="w-4 h-4 text-(--text-muted) group-hover:text-(--text) group-hover:translate-x-0.5 transition-all"/>
                                    </div>
                                </button>
                            );
                        })}
                    </div>
                )}
            </Card>
        </div>
    );
}
