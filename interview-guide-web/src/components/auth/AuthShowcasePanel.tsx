import {Link} from 'react-router-dom';
import {AnimatePresence, motion} from 'framer-motion';
import {BookOpen, CheckCircle2, FileText, KeyRound, Lock, Mic, Sparkles} from 'lucide-react';
import {ROUTES} from '../../constants/routes';
import {Badge} from '../ui';

interface AuthShowcasePanelProps {
    mode: 'login' | 'register';
}

const MINI_WAVE = [28, 52, 74, 42, 86, 60, 44, 72, 36];

const VALUE_POINTS = [
    {
        icon: Mic,
        title: '文字 + 实时语音双模面试',
        desc: '10+ 岗位 Skill 与 JD 定制，支持断点续答与 VAD 自动断句。',
    },
    {
        icon: BookOpen,
        title: '个人知识库 RAG 与专项题库',
        desc: '笔记自动分块向量化，支持流式问答与严格容量校验的专项刷题。',
    },
    {
        icon: KeyRound,
        title: '私有数据隔离 & BYOK 模型自由',
        desc: '简历、记录与私有 API Key 按账号独立隔离加密，兼顾系统兜底。',
    },
] as const;

export default function AuthShowcasePanel({mode}: AuthShowcasePanelProps) {
    return (
        <aside className="relative hidden lg:flex lg:col-span-6 xl:col-span-7 flex-col justify-between p-10 xl:p-14 border-r border-(--border) bg-(--surface) overflow-hidden">
            {/* 细腻几何点阵 */}
            <div
                aria-hidden="true"
                className="pointer-events-none absolute inset-0 opacity-[0.45] dark:opacity-[0.2]"
                style={{
                    backgroundImage:
                        'radial-gradient(color-mix(in srgb, var(--text) 16%, transparent) 1px, transparent 1px)',
                    backgroundSize: '26px 26px',
                    maskImage: 'radial-gradient(ellipse 80% 75% at 40% 45%, black 30%, transparent 100%)',
                    WebkitMaskImage:
                        'radial-gradient(ellipse 80% 75% at 40% 45%, black 30%, transparent 100%)',
                }}
            />

            {/* 克制的底部与顶部 AI 三色虹彩柔光 */}
            <div
                aria-hidden="true"
                className="pointer-events-none absolute -top-28 -left-20 w-96 h-72 rounded-full opacity-20 dark:opacity-18 blur-3xl"
                style={{background: 'var(--gradient-ai)'}}
            />
            <div
                aria-hidden="true"
                className="pointer-events-none absolute -bottom-32 right-8 w-80 h-64 rounded-full opacity-15 dark:opacity-15 blur-3xl"
                style={{background: 'var(--gradient-ai)'}}
            />

            {/* 顶部品牌标志 */}
            <div className="relative z-10 flex items-center justify-between">
                <Link to={ROUTES.landing} className="inline-flex items-center gap-2.5 group">
                    <span
                        aria-hidden="true"
                        className="w-3 h-3 rounded-full shrink-0 transition-transform duration-200 group-hover:scale-110"
                        style={{background: 'var(--gradient-ai)'}}
                    />
                    <span className="font-semibold text-[16px] tracking-tight text-(--text)">
                        IntGuide
                    </span>
                    <span className="inline-flex items-center px-2 py-0.5 rounded-full text-[11px] font-medium bg-(--surface-sunken) text-(--text-muted) border border-(--border)">
                        AI 面试官
                    </span>
                </Link>

                <span className="inline-flex items-center gap-1.5 text-xs font-mono text-(--text-muted)">
                    <Lock className="w-3.5 h-3.5"/>
                    <span>单用户隔离工作台</span>
                </span>
            </div>

            {/* 中部核心叙事 + 微缩实时预览卡 */}
            <div className="relative z-10 my-auto py-8 max-w-xl space-y-8">
                <AnimatePresence mode="wait">
                    <motion.div
                        key={mode}
                        initial={{opacity: 0, y: 10}}
                        animate={{opacity: 1, y: 0}}
                        exit={{opacity: 0, y: -8}}
                        transition={{duration: 0.24, ease: [0.32, 0.72, 0, 1]}}
                        className="space-y-3"
                    >
                        <Badge variant="ai">
                            <Sparkles className="w-3 h-3"/>
                            <span>{mode === 'login' ? '欢迎回到备考闭环' : '创建你的专属备考空间'}</span>
                        </Badge>
                        <h2 className="text-3xl xl:text-4xl font-bold tracking-tight text-(--text) leading-[1.18]">
                            {mode === 'login' ? (
                                <>
                                    每一次复盘，都在拉近你与{' '}
                                    <span
                                        className="bg-clip-text text-transparent"
                                        style={{backgroundImage: 'var(--gradient-ai)'}}
                                    >
                                        理想 Offer
                                    </span>{' '}
                                    的距离
                                </>
                            ) : (
                                <>
                                    3 分钟搭建你的{' '}
                                    <span
                                        className="bg-clip-text text-transparent"
                                        style={{backgroundImage: 'var(--gradient-ai)'}}
                                    >
                                        全流程 AI 面试官
                                    </span>
                                </>
                            )}
                        </h2>
                        <p className="text-sm xl:text-[15px] text-(--text-subtle) leading-relaxed">
                            {mode === 'login'
                                ? '继续查看你的简历多维诊断、恢复未完成的模拟面试，或与个人 RAG 知识库展开针对性复习。'
                                : '注册即拥有独立隔离的简历库、文字与实时语音模拟面试室、私有知识库题库与面试日程看板。'}
                        </p>
                    </motion.div>
                </AnimatePresence>

                {/* 微缩沉浸式工作台卡片 */}
                <div className="rounded-2xl border border-(--border) bg-(--bg)/85 backdrop-blur-sm p-5 shadow-(--shadow-md) space-y-4">
                    <div className="flex items-center justify-between gap-3">
                        <div className="flex items-center gap-2.5 min-w-0">
                            <span
                                className="w-8 h-8 rounded-xl inline-flex items-center justify-center text-white shrink-0"
                                style={{background: 'var(--gradient-ai)'}}
                            >
                                <Mic className="w-4 h-4"/>
                            </span>
                            <div className="min-w-0">
                                <div className="text-xs font-semibold text-(--text) truncate">
                                    实时语音面试 · 技术深挖阶段
                                </div>
                                <div className="text-[11px] font-mono text-(--text-muted)">
                                    WebSocket ASR + 句子级并发 TTS
                                </div>
                            </div>
                        </div>

                        {/* 动态微型声波 */}
                        <div className="h-7 flex items-center gap-1 shrink-0" aria-hidden="true">
                            {MINI_WAVE.map((height, idx) => (
                                <motion.span
                                    key={idx}
                                    className="w-1 rounded-full"
                                    style={{background: 'var(--gradient-ai)'}}
                                    animate={{
                                        height: [
                                            `${Math.max(24, height * 0.4)}%`,
                                            `${height}%`,
                                            `${Math.max(26, height * 0.5)}%`,
                                        ],
                                    }}
                                    transition={{
                                        duration: 1.3 + (idx % 3) * 0.25,
                                        repeat: Infinity,
                                        ease: 'easeInOut',
                                        delay: idx * 0.07,
                                    }}
                                />
                            ))}
                        </div>
                    </div>

                    <div className="grid grid-cols-3 gap-2.5">
                        <div className="rounded-xl p-3 bg-(--surface) border border-(--border)">
                            <div className="flex items-center gap-1.5 text-[11px] text-(--text-muted)">
                                <FileText className="w-3 h-3"/>
                                <span>简历诊断</span>
                            </div>
                            <div className="mt-1 flex items-baseline gap-1">
                                <span className="text-lg font-bold font-mono tabular-nums text-(--text)">88</span>
                                <span className="text-[11px] text-(--text-muted)">/ 100</span>
                            </div>
                        </div>

                        <div className="rounded-xl p-3 bg-(--surface) border border-(--border)">
                            <div className="flex items-center gap-1.5 text-[11px] text-(--text-muted)">
                                <BookOpen className="w-3 h-3"/>
                                <span>知识库题库</span>
                            </div>
                            <div className="mt-1 inline-flex items-center gap-1 text-xs font-semibold text-(--success)">
                                <CheckCircle2 className="w-3.5 h-3.5"/>
                                <span>已向量化</span>
                            </div>
                        </div>

                        <div className="rounded-xl p-3 bg-(--surface) border border-(--border)">
                            <div className="flex items-center gap-1.5 text-[11px] text-(--text-muted)">
                                <Lock className="w-3 h-3"/>
                                <span>模型策略</span>
                            </div>
                            <div className="mt-1 text-xs font-semibold text-(--text) font-mono">
                                BYOK / 兜底
                            </div>
                        </div>
                    </div>
                </div>

                {/* 三条精炼价值点 */}
                <ul className="space-y-3.5">
                    {VALUE_POINTS.map((item) => {
                        const Icon = item.icon;
                        return (
                            <li key={item.title} className="flex items-start gap-3">
                                <span className="mt-0.5 w-7 h-7 rounded-lg bg-(--surface-sunken) border border-(--border) text-(--text) inline-flex items-center justify-center shrink-0">
                                    <Icon className="w-3.5 h-3.5"/>
                                </span>
                                <div className="min-w-0">
                                    <div className="text-sm font-semibold text-(--text) leading-snug">
                                        {item.title}
                                    </div>
                                    <p className="text-xs text-(--text-muted) leading-relaxed mt-0.5">
                                        {item.desc}
                                    </p>
                                </div>
                            </li>
                        );
                    })}
                </ul>
            </div>

            {/* 底部隐私承诺 */}
            <div className="relative z-10 flex items-center justify-between text-xs text-(--text-muted) pt-4 border-t border-(--border-color-subtle)">
                <span>JWT 无状态鉴权 · 个人数据严格隔离</span>
                <span className="font-mono">IntGuide Workspace</span>
            </div>
        </aside>
    );
}
