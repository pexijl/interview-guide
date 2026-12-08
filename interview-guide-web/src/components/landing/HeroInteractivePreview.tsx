import {useState} from 'react';
import {AnimatePresence, motion} from 'framer-motion';
import {
    BookOpen,
    Calendar,
    CheckCircle2,
    FileCheck2,
    FileText,
    Mic,
    Radio,
    Sparkles,
    Video,
} from 'lucide-react';
import {Badge} from '../ui';

type PreviewTabId = 'voice' | 'resume' | 'rag' | 'schedule';

interface PreviewTab {
    id: PreviewTabId;
    label: string;
    shortLabel: string;
    icon: typeof Mic;
    caption: string;
}

const PREVIEW_TABS: PreviewTab[] = [
    {
        id: 'voice',
        label: '实时语音面试',
        shortLabel: '语音面试',
        icon: Mic,
        caption: '阶段推进 · WebSocket ASR + TTS · VAD 自动断句',
    },
    {
        id: 'resume',
        label: '简历 AI 诊断',
        shortLabel: '简历诊断',
        icon: FileText,
        caption: '结构化多维评分 · 逐段修改建议 · 一键导出 PDF',
    },
    {
        id: 'rag',
        label: '知识库 RAG & 题库',
        shortLabel: '知识库',
        icon: BookOpen,
        caption: '多文档联合检索 · SSE 流式问答 · 专项题库出题',
    },
    {
        id: 'schedule',
        label: '面试日程解析',
        shortLabel: '面试日程',
        icon: Calendar,
        caption: '粘贴飞书/腾讯会议/Zoom 通知 · 规则 + AI 双引擎提取',
    },
];

const VOICE_STAGES = [
    {label: '自我介绍', state: 'done'},
    {label: '技术考察', state: 'active'},
    {label: '项目深挖', state: 'pending'},
    {label: 'HR 反问', state: 'pending'},
] as const;

const WAVE_BARS = [24, 44, 62, 38, 76, 52, 88, 66, 42, 74, 58, 32, 68, 48, 28];

const RESUME_SCORES = [
    {label: '核心项目深度', score: 91, tone: 'var(--score-excellent)'},
    {label: '岗位关键词匹配', score: 86, tone: 'var(--text)'},
    {label: '量化成果表达', score: 74, tone: 'var(--score-fair)'},
    {label: '版面与可读性', score: 93, tone: 'var(--score-excellent)'},
] as const;

const SCHEDULE_ITEMS = [
    {
        company: '某头部互联网 · 后端一面',
        time: '周四 15:00 - 16:00',
        channel: '飞书视频会议',
        status: '待面试',
        badgeVariant: 'info' as const,
    },
    {
        company: 'AI 基础设施团队 · 技术二面',
        time: '周五 19:30 - 20:30',
        channel: '腾讯会议',
        status: '已确认',
        badgeVariant: 'success' as const,
    },
] as const;

export default function HeroInteractivePreview() {
    const [activeTab, setActiveTab] = useState<PreviewTabId>('voice');
    const currentTab = PREVIEW_TABS.find((t) => t.id === activeTab) ?? PREVIEW_TABS[0];

    return (
        <div className="relative mx-auto max-w-5xl">
            {/* 极克制的顶部 AI 虹彩柔光背景 */}
            <div
                aria-hidden="true"
                className="pointer-events-none absolute -inset-x-6 -top-8 h-48 rounded-full opacity-25 dark:opacity-20 blur-3xl"
                style={{background: 'var(--gradient-ai)'}}
            />

            <div className="relative rounded-[24px] border border-(--border) bg-(--surface) shadow-(--shadow-lg) overflow-hidden">
                {/* 窗口顶栏 + 场景切换 Tab */}
                <div className="px-4 sm:px-5 py-3 border-b border-(--border) bg-(--surface-sunken)/70 flex flex-wrap items-center justify-between gap-3">
                    <div className="flex items-center gap-2">
                        <span className="w-2.5 h-2.5 rounded-full bg-(--border)"/>
                        <span className="w-2.5 h-2.5 rounded-full bg-(--border)"/>
                        <span className="w-2.5 h-2.5 rounded-full bg-(--border)"/>
                        <span className="ml-2 text-xs font-mono text-(--text-muted) hidden sm:inline">
                            intguide.app / workspace
                        </span>
                    </div>

                    <div
                        role="tablist"
                        aria-label="产品能力预览"
                        className="flex items-center gap-1 p-1 rounded-full bg-(--surface) border border-(--border) overflow-x-auto max-w-full"
                    >
                        {PREVIEW_TABS.map((tab) => {
                            const Icon = tab.icon;
                            const isActive = tab.id === activeTab;
                            return (
                                <button
                                    key={tab.id}
                                    type="button"
                                    role="tab"
                                    aria-selected={isActive}
                                    onClick={() => setActiveTab(tab.id)}
                                    className={[
                                        'inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-medium transition-all whitespace-nowrap cursor-pointer',
                                        isActive
                                            ? 'bg-(--primary) text-(--on-primary) shadow-xs'
                                            : 'text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken)',
                                    ].join(' ')}
                                >
                                    <Icon className="w-3.5 h-3.5 shrink-0"/>
                                    <span className="hidden sm:inline">{tab.label}</span>
                                    <span className="sm:hidden">{tab.shortLabel}</span>
                                </button>
                            );
                        })}
                    </div>
                </div>

                {/* 场景主画布 */}
                <div className="p-5 sm:p-7 min-h-[370px] flex flex-col justify-between bg-(--surface)">
                    <AnimatePresence mode="wait">
                        {activeTab === 'voice' && (
                            <motion.div
                                key="voice"
                                initial={{opacity: 0, y: 10}}
                                animate={{opacity: 1, y: 0}}
                                exit={{opacity: 0, y: -8}}
                                transition={{duration: 0.22}}
                                className="space-y-5"
                            >
                                {/* 阶段进度条 */}
                                <div className="flex flex-wrap items-center justify-between gap-3">
                                    <div className="flex items-center gap-2 flex-wrap">
                                        {VOICE_STAGES.map((stage, index) => (
                                            <div key={stage.label} className="inline-flex items-center gap-2">
                                                <span
                                                    className={[
                                                        'inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-medium border',
                                                        stage.state === 'active'
                                                            ? 'border-(--text) bg-(--surface-sunken) text-(--text)'
                                                            : stage.state === 'done'
                                                                ? 'border-transparent bg-(--success-soft) text-(--success)'
                                                                : 'border-(--border) text-(--text-muted)',
                                                    ].join(' ')}
                                                >
                                                    {stage.state === 'done' && <CheckCircle2 className="w-3 h-3"/>}
                                                    {stage.state === 'active' && (
                                                        <span
                                                            className="w-1.5 h-1.5 rounded-full animate-pulse"
                                                            style={{background: 'var(--gradient-ai)'}}
                                                        />
                                                    )}
                                                    {stage.label}
                                                </span>
                                                {index < VOICE_STAGES.length - 1 && (
                                                    <span className="text-(--text-disabled) text-xs">/</span>
                                                )}
                                            </div>
                                        ))}
                                    </div>
                                    <div className="inline-flex items-center gap-2 font-mono text-xs text-(--text-muted) tabular-nums">
                                        <Radio className="w-3.5 h-3.5 text-(--success)"/>
                                        <span>VAD 自动断句已开启 · 08:42</span>
                                    </div>
                                </div>

                                {/* 双向对话 + 声波面板 */}
                                <div className="grid grid-cols-1 lg:grid-cols-12 gap-4">
                                    {/* AI 面试官声波卡片 */}
                                    <div className="lg:col-span-5 rounded-2xl p-5 border border-(--border) flex flex-col justify-between gap-5"
                                         style={{background: 'var(--gradient-ai-subtle)'}}
                                    >
                                        <div className="flex items-center justify-between">
                                            <Badge variant="ai">
                                                <Sparkles className="w-3 h-3"/>
                                                <span>AI 面试官 · 追问中</span>
                                            </Badge>
                                            <span className="text-[11px] font-mono text-(--text-muted)">
                                                java-backend
                                            </span>
                                        </div>

                                        {/* 动态虹彩声波 */}
                                        <div className="h-20 flex items-center justify-center gap-1.5" aria-hidden="true">
                                            {WAVE_BARS.map((height, idx) => (
                                                <motion.span
                                                    key={idx}
                                                    className="w-1.5 rounded-full"
                                                    style={{background: 'var(--gradient-ai)'}}
                                                    animate={{
                                                        height: [
                                                            `${Math.max(18, height * 0.45)}%`,
                                                            `${height}%`,
                                                            `${Math.max(20, height * 0.55)}%`,
                                                        ],
                                                    }}
                                                    transition={{
                                                        duration: 1.4 + (idx % 4) * 0.25,
                                                        repeat: Infinity,
                                                        ease: 'easeInOut',
                                                        delay: idx * 0.06,
                                                    }}
                                                />
                                            ))}
                                        </div>

                                        <div className="flex items-center justify-between text-xs text-(--text-subtle)">
                                            <span>句子级并发 TTS 播报</span>
                                            <span className="font-mono text-(--text-muted)">回声防护 ON</span>
                                        </div>
                                    </div>

                                    {/* 实时字幕对话区 */}
                                    <div className="lg:col-span-7 rounded-2xl p-5 border border-(--border) bg-(--surface-sunken)/45 space-y-3.5 text-left">
                                        <div className="rounded-xl p-3.5 border border-(--border)"
                                             style={{background: 'var(--bubble-ai-bg)'}}
                                        >
                                            <div className="text-[11px] font-semibold text-(--text-muted) mb-1">
                                                AI 面试官 · 深度追问
                                            </div>
                                            <p className="text-sm leading-relaxed text-(--text)">
                                                你提到使用 Redis Stream 做异步任务解耦，如果评估消费者在处理中途宕机，如何保证消息不丢且不重复扣减状态？
                                            </p>
                                        </div>

                                        <div className="rounded-xl p-3.5 bg-(--surface) border border-(--border)">
                                            <div className="flex items-center justify-between text-[11px] text-(--text-muted) mb-1">
                                                <span className="font-semibold">候选人实时转写（ASR）</span>
                                                <span className="font-mono text-(--success)">识别中...</span>
                                            </div>
                                            <p className="text-sm leading-relaxed text-(--text-subtle)">
                                                我们会结合 Consumer Group 的 Pending 列表做超时认领，并在状态流转层用唯一请求 ID 保证幂等更新...
                                            </p>
                                        </div>
                                    </div>
                                </div>
                            </motion.div>
                        )}

                        {activeTab === 'resume' && (
                            <motion.div
                                key="resume"
                                initial={{opacity: 0, y: 10}}
                                animate={{opacity: 1, y: 0}}
                                exit={{opacity: 0, y: -8}}
                                transition={{duration: 0.22}}
                                className="grid grid-cols-1 lg:grid-cols-12 gap-5 text-left"
                            >
                                {/* 左侧总分与维度 */}
                                <div className="lg:col-span-5 rounded-2xl p-5 border border-(--border) bg-(--surface-sunken)/45 space-y-4">
                                    <div className="flex items-start justify-between">
                                        <div>
                                            <div className="text-xs text-(--text-muted)">综合竞争力评分</div>
                                            <div className="mt-1 flex items-baseline gap-1.5">
                                                <span className="text-4xl font-bold font-mono tabular-nums text-(--text)">
                                                    88
                                                </span>
                                                <span className="text-sm text-(--text-muted)">/ 100</span>
                                            </div>
                                        </div>
                                        <Badge variant="success">
                                            <FileCheck2 className="w-3 h-3"/>
                                            <span>可导出 PDF 报告</span>
                                        </Badge>
                                    </div>

                                    <div className="space-y-3 pt-1">
                                        {RESUME_SCORES.map((item) => (
                                            <div key={item.label} className="space-y-1">
                                                <div className="flex items-center justify-between text-xs">
                                                    <span className="text-(--text-subtle)">{item.label}</span>
                                                    <span className="font-mono font-semibold tabular-nums text-(--text)">
                                                        {item.score}
                                                    </span>
                                                </div>
                                                <div className="h-1.5 rounded-full bg-(--border)/60 overflow-hidden">
                                                    <div
                                                        className="h-full rounded-full"
                                                        style={{
                                                            width: `${item.score}%`,
                                                            backgroundColor: item.tone,
                                                        }}
                                                    />
                                                </div>
                                            </div>
                                        ))}
                                    </div>
                                </div>

                                {/* 右侧优化建议 */}
                                <div className="lg:col-span-7 rounded-2xl p-5 border border-(--border) bg-(--surface) space-y-3.5">
                                    <div className="flex items-center justify-between">
                                        <span className="text-sm font-semibold text-(--text)">AI 诊断与优化建议</span>
                                        <Badge variant="ai">自动关联模拟面试</Badge>
                                    </div>

                                    <div className="space-y-2.5">
                                        <div className="p-3.5 rounded-xl bg-(--surface-sunken)/55 border border-(--border)">
                                            <div className="text-xs font-semibold text-(--text) mb-1">
                                                1. 补充性能指标对比（高优先级）
                                            </div>
                                            <p className="text-xs leading-relaxed text-(--text-subtle)">
                                                “优化接口响应速度”建议量化为具体 P99 耗时变化与并发 QPS 提升幅度，并说明定位瓶颈的 Profiling 工具。
                                            </p>
                                        </div>
                                        <div className="p-3.5 rounded-xl bg-(--surface-sunken)/55 border border-(--border)">
                                            <div className="text-xs font-semibold text-(--text) mb-1">
                                                2. 预判高频深挖点（已同步至面试题纲）
                                            </div>
                                            <p className="text-xs leading-relaxed text-(--text-subtle)">
                                                简历中提及分布式锁与缓存一致性方案，模拟面试将自动围绕主从切换锁失效、延迟双删边界条件展开追问。
                                            </p>
                                        </div>
                                    </div>
                                </div>
                            </motion.div>
                        )}

                        {activeTab === 'rag' && (
                            <motion.div
                                key="rag"
                                initial={{opacity: 0, y: 10}}
                                animate={{opacity: 1, y: 0}}
                                exit={{opacity: 0, y: -8}}
                                transition={{duration: 0.22}}
                                className="grid grid-cols-1 lg:grid-cols-12 gap-5 text-left"
                            >
                                {/* 左侧：个人知识库 + 题库容量 */}
                                <div className="lg:col-span-5 rounded-2xl p-5 border border-(--border) bg-(--surface-sunken)/45 space-y-3.5">
                                    <div className="flex items-center justify-between">
                                        <span className="text-xs font-semibold text-(--text)">已向量化知识库</span>
                                        <span className="text-[11px] font-mono text-(--success)">VECTORIZED</span>
                                    </div>
                                    <div className="space-y-2">
                                        {[
                                            {name: 'Redis 底层与高可用笔记.md', chunks: '42 分块', qs: '18 启用题'},
                                            {name: 'JVM 调优与 GC 实战.pdf', chunks: '68 分块', qs: '24 启用题'},
                                            {name: '系统设计高频题汇总.docx', chunks: '55 分块', qs: '16 启用题'},
                                        ].map((doc) => (
                                            <div
                                                key={doc.name}
                                                className="p-3 rounded-xl bg-(--surface) border border-(--border) flex items-center justify-between gap-2"
                                            >
                                                <div className="min-w-0">
                                                    <div className="text-xs font-medium text-(--text) truncate">
                                                        {doc.name}
                                                    </div>
                                                    <div className="text-[11px] text-(--text-muted) font-mono mt-0.5">
                                                        {doc.chunks} · {doc.qs}
                                                    </div>
                                                </div>
                                                <CheckCircle2 className="w-4 h-4 text-(--success) shrink-0"/>
                                            </div>
                                        ))}
                                    </div>
                                </div>

                                {/* 右侧：RAG 问答 & 容量校验 */}
                                <div className="lg:col-span-7 rounded-2xl p-5 border border-(--border) bg-(--surface) space-y-3.5">
                                    <div className="flex items-center justify-between">
                                        <Badge variant="ai">RAG 联合检索 · SSE 流式输出</Badge>
                                        <span className="text-[11px] font-mono text-(--text-muted)">Top-K 相似度匹配</span>
                                    </div>
                                    <div className="p-3.5 rounded-xl bg-(--surface-sunken)/60 text-xs text-(--text) font-medium">
                                        Q：结合我的 Redis 笔记，总结缓存雪崩与击穿的工程级防护方案，并出一道带 2 轮追问的专项题。
                                    </div>
                                    <div className="p-3.5 rounded-xl border border-(--border) space-y-2"
                                         style={{background: 'var(--gradient-ai-subtle)'}}
                                    >
                                        <p className="text-xs leading-relaxed text-(--text-subtle)">
                                            基于 <span className="font-mono text-(--text)">Redis 底层与高可用笔记.md</span> 片段：
                                            雪崩侧重于随机 TTL 抖动与多级缓存兜底；击穿侧重于互斥锁重建或逻辑过期异步刷新...
                                        </p>
                                        <div className="pt-2 border-t border-(--border)/70 flex flex-wrap items-center gap-2">
                                            <Badge variant="neutral">专项面试容量校验：已满足 5 题 × 2 追问</Badge>
                                            <Badge variant="success">草稿 / 启用态可控</Badge>
                                        </div>
                                    </div>
                                </div>
                            </motion.div>
                        )}

                        {activeTab === 'schedule' && (
                            <motion.div
                                key="schedule"
                                initial={{opacity: 0, y: 10}}
                                animate={{opacity: 1, y: 0}}
                                exit={{opacity: 0, y: -8}}
                                transition={{duration: 0.22}}
                                className="grid grid-cols-1 lg:grid-cols-12 gap-5 text-left"
                            >
                                {/* 左侧：粘贴邀请解析 */}
                                <div className="lg:col-span-6 rounded-2xl p-5 border border-(--border) bg-(--surface-sunken)/45 space-y-3">
                                    <div className="flex items-center justify-between">
                                        <span className="text-xs font-semibold text-(--text)">粘贴面试邀请原文</span>
                                        <Badge variant="ai">规则 + AI 双引擎解析</Badge>
                                    </div>
                                    <div className="p-3.5 rounded-xl bg-(--surface) border border-(--border) font-mono text-xs leading-relaxed text-(--text-subtle)">
                                        【面试邀请】您好，邀请您参加后端研发工程师一面。
                                        <br/>
                                        时间：本周四 15:00-16:00
                                        <br/>
                                        形式：飞书视频会议（会议号 892 410 321）
                                    </div>
                                    <div className="flex flex-wrap gap-2 text-[11px] text-(--text-muted)">
                                        <span className="px-2.5 py-1 rounded-full bg-(--surface) border border-(--border)">
                                            自动识别公司与岗位
                                        </span>
                                        <span className="px-2.5 py-1 rounded-full bg-(--surface) border border-(--border)">
                                            自动抽取会议链接
                                        </span>
                                        <span className="px-2.5 py-1 rounded-full bg-(--surface) border border-(--border)">
                                            过期状态自动流转
                                        </span>
                                    </div>
                                </div>

                                {/* 右侧：结构化排期列表 */}
                                <div className="lg:col-span-6 rounded-2xl p-5 border border-(--border) bg-(--surface) space-y-3">
                                    <div className="flex items-center justify-between">
                                        <span className="text-xs font-semibold text-(--text)">日 / 周 / 月排期同步</span>
                                        <span className="text-[11px] text-(--text-muted)">支持拖拽改期</span>
                                    </div>
                                    <div className="space-y-2.5">
                                        {SCHEDULE_ITEMS.map((item) => (
                                            <div
                                                key={item.company}
                                                className="p-3.5 rounded-xl border border-(--border) bg-(--surface-sunken)/35 flex items-start justify-between gap-3"
                                            >
                                                <div className="space-y-1">
                                                    <div className="text-sm font-semibold text-(--text)">
                                                        {item.company}
                                                    </div>
                                                    <div className="flex items-center gap-2 text-xs text-(--text-muted) font-mono">
                                                        <span>{item.time}</span>
                                                        <span>·</span>
                                                        <span className="inline-flex items-center gap-1 font-sans">
                                                            <Video className="w-3 h-3"/>
                                                            {item.channel}
                                                        </span>
                                                    </div>
                                                </div>
                                                <Badge variant={item.badgeVariant}>{item.status}</Badge>
                                            </div>
                                        ))}
                                    </div>
                                </div>
                            </motion.div>
                        )}
                    </AnimatePresence>

                    {/* 底部状态条 */}
                    <div className="mt-5 pt-4 border-t border-(--border-color-subtle) flex flex-wrap items-center justify-between gap-2 text-xs text-(--text-muted)">
                        <span>{currentTab.caption}</span>
                        <span className="font-mono">单用户私有空间 · 零数据串扰</span>
                    </div>
                </div>
            </div>
        </div>
    );
}
