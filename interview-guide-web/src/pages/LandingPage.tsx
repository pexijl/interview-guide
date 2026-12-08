import {Link} from 'react-router-dom';
import {motion} from 'framer-motion';
import {
    ArrowRight,
    BookOpen,
    Calendar,
    Check,
    Cpu,
    Database,
    FileStack,
    KeyRound,
    Lock,
    MessageSquare,
    Mic,
    RefreshCw,
    ShieldCheck,
    Sliders,
    Sparkles,
} from 'lucide-react';
import heroBg from '../assets/landing/hero-bg02_1K.webp';
import ctaBg from '../assets/landing/hero-bg01_1K.webp';
import LandingNavbar from '../components/landing/LandingNavbar';
import HeroInteractivePreview from '../components/landing/HeroInteractivePreview';
import SkillMatrixSection from '../components/landing/SkillMatrixSection';
import {Badge, Button} from '../components/ui';
import {ROUTES} from '../constants/routes';
import {useAuth} from '../context/AuthContext';

const HERO_HIGHLIGHTS = [
    '10+ 岗位 Skill 与 JD 定制',
    '实时语音 + 服务端 VAD 断句',
    '个人 RAG 知识库与专项题库',
    '数据私有隔离 · 支持 BYOK',
] as const;

const WORKFLOW_STEPS = [
    {
        step: '01',
        title: '导入简历与个人知识库',
        description:
            '上传 PDF / DOCX / Markdown 简历与技术笔记，异步引擎自动完成简历多维评分、优化建议生成与知识库分块向量化。',
        chips: ['内容哈希防重复', 'PDF 诊断报告', '多文档分类管理'],
    },
    {
        step: '02',
        title: '高还原 1v1 模拟实战',
        description:
            '关联简历、目标岗位 Skill、粘贴 JD 或个人知识库题库，自由选择文字追问或阶段化实时语音面试，还原真实高压追问。',
        chips: ['断点续答不丢失', '历史题目去重', '实时字幕与回声防护'],
    },
    {
        step: '03',
        title: '统一复盘与日程闭环',
        description:
            '交卷后统一异步评估引擎输出总分、逐题评价与改进方向；同步粘贴飞书/腾讯会议/Zoom 通知管理真实面试排期。',
        chips: ['统一异步评估报告', '规则 + AI 日程解析', '能力趋势追踪'],
    },
] as const;

const ARCHITECTURE_PILLARS = [
    {
        icon: Lock,
        title: '严格用户级数据隔离',
        description:
            '简历、文字/语音面试记录、个人知识库、题库与面试日程全部按账号私有隔离，底层越权护栏防止水平越权读写。',
    },
    {
        icon: KeyRound,
        title: 'SYSTEM 兜底 + USER BYOK',
        description:
            '开箱即享系统默认模型兜底；也可独立接入个人私有供应商 API Key（加密落盘），按 CHAT / EMBEDDING / ASR / TTS 灵活切换。',
    },
    {
        icon: RefreshCw,
        title: '异步队列与容错恢复',
        description:
            '简历诊断、向量化、出题与评估全部异步解耦执行，失败自动重试；模拟面试支持请求幂等与中断后断点恢复。',
    },
] as const;

const fadeUpProps = {
    initial: {opacity: 0, y: 18},
    whileInView: {opacity: 1, y: 0},
    viewport: {once: true, amount: 0.2 as const},
    transition: {duration: 0.4, ease: [0.32, 0.72, 0, 1] as const},
};

export default function LandingPage() {
    const {status} = useAuth();
    const isAuthenticated = status === 'authenticated';
    const primaryCtaTo = isAuthenticated ? ROUTES.home : `${ROUTES.login}?mode=register`;
    const primaryCtaLabel = isAuthenticated ? '进入我的工作台' : '免费开启模拟面试';

    return (
        <div className="min-h-screen bg-(--bg) text-(--text) flex flex-col">
            <LandingNavbar/>

            <main className="flex-1">
                {/* ==================== Hero 首屏 ==================== */}
                <section className="relative overflow-hidden pt-14 pb-20 sm:pt-20 sm:pb-28">
                    {/* 首屏背景图：深色主题压暗以保证文字对比 */}
                    <img
                        src={heroBg}
                        alt=""
                        aria-hidden="true"
                        fetchPriority="high"
                        className="pointer-events-none absolute inset-0 h-full w-full object-cover object-center dark:opacity-20"
                        style={{
                            maskImage: 'linear-gradient(to bottom, black 55%, transparent 100%)',
                            WebkitMaskImage: 'linear-gradient(to bottom, black 55%, transparent 100%)',
                        }}
                    />

                    <div className="relative mx-auto max-w-(--container-page) px-4 sm:px-6 lg:px-8">
                        <motion.div
                            initial={{opacity: 0, y: 16}}
                            animate={{opacity: 1, y: 0}}
                            transition={{duration: 0.45, ease: [0.32, 0.72, 0, 1]}}
                            className="mx-auto max-w-3xl text-center space-y-6"
                        >
                            {/* 顶部标签 */}
                            <div
                                className="inline-flex items-center gap-2 px-3.5 py-1.5 rounded-full border border-(--border) bg-(--surface) shadow-xs text-xs font-medium text-(--text-subtle)">
                                <span
                                    aria-hidden="true"
                                    className="w-2 h-2 rounded-full shrink-0"
                                    style={{background: 'var(--gradient-ai)'}}
                                />
                                <span>全流程智能 AI 面试准备平台 · 文字 / 实时语音 / RAG 知识库</span>
                            </div>

                            {/* 主标题 */}
                            <h1 className="text-4xl sm:text-5xl lg:text-[56px] font-bold tracking-tight text-(--text) leading-[1.12]">
                                把每一次面试准备，
                                <br className="hidden sm:inline"/>
                                变成
                                <span
                                    className="bg-clip-text text-transparent mx-1"
                                    style={{backgroundImage: 'var(--gradient-ai)'}}
                                >
                                    稳拿 Offer
                                </span>
                                的复盘闭环
                            </h1>

                            {/* 副标题 */}
                            <p className="mx-auto max-w-2xl text-base sm:text-lg text-(--text-subtle) leading-relaxed text-balance">
                                打通「简历深度诊断 → 文字与实时语音模拟面试 → 个人知识库 RAG 刷题 → 面试日程解析 →
                                统一评估报告」完整链路，助你用工程化节奏赢下每一场面试。
                            </p>

                            {/* 双 CTA */}
                            <div className="pt-2 flex flex-wrap items-center justify-center gap-3">
                                <Link to={primaryCtaTo}>
                                    <Button variant="ai" size="lg">
                                        <Sparkles className="w-4 h-4"/>
                                        <span>{primaryCtaLabel}</span>
                                        <ArrowRight className="w-4 h-4"/>
                                    </Button>
                                </Link>
                                <a href="#features">
                                    <Button variant="secondary" size="lg">
                                        <span>探索核心能力</span>
                                    </Button>
                                </a>
                            </div>

                            {/* 真实能力信任行 */}
                            <div
                                className="pt-4 flex flex-wrap items-center justify-center gap-x-6 gap-y-2 text-xs text-(--text-muted)">
                                {HERO_HIGHLIGHTS.map((item) => (
                                    <span key={item} className="inline-flex items-center gap-1.5">
                                        <Check className="w-3.5 h-3.5 text-(--text)"/>
                                        <span>{item}</span>
                                    </span>
                                ))}
                            </div>
                        </motion.div>

                        {/* 交互式工作台预览 */}
                        <motion.div
                            initial={{opacity: 0, y: 24}}
                            animate={{opacity: 1, y: 0}}
                            transition={{duration: 0.55, delay: 0.12, ease: [0.32, 0.72, 0, 1]}}
                            className="mt-12 sm:mt-16"
                        >
                            <HeroInteractivePreview/>
                        </motion.div>
                    </div>
                </section>

                {/* ==================== 核心能力 Bento Grid ==================== */}
                <section id="features" className="scroll-mt-20 py-20 sm:py-24 border-t border-(--border-color-subtle)">
                    <div className="mx-auto max-w-(--container-page) px-4 sm:px-6 lg:px-8">
                        <motion.div {...fadeUpProps} className="max-w-2xl space-y-3 mb-12">
                            <Badge variant="neutral">六大核心模块</Badge>
                            <h2 className="text-2xl sm:text-3xl font-bold tracking-tight text-(--text)">
                                从改简历到真实终面，一套工作台全部覆盖
                            </h2>
                            <p className="text-sm sm:text-base text-(--text-subtle) leading-relaxed">
                                告别碎片化的文档、零散题单和冷冰冰的问答框。每个模块相互打通，让你的简历、笔记与历史面试彼此赋能。
                            </p>
                        </motion.div>

                        <div className="grid grid-cols-1 md:grid-cols-6 gap-5">
                            {/* 1. 大卡：文字 + 实时语音双模模拟面试 */}
                            <motion.div
                                {...fadeUpProps}
                                className="md:col-span-4 ui-card ui-card--surface flex flex-col justify-between gap-6 relative overflow-hidden"
                                style={{background: 'var(--gradient-ai-subtle)'}}
                            >
                                <div className="space-y-3 max-w-xl">
                                    <div className="flex items-center gap-2.5">
                                        <span
                                            className="w-9 h-9 rounded-xl bg-(--primary) text-(--on-primary) inline-flex items-center justify-center">
                                            <Mic className="w-4 h-4"/>
                                        </span>
                                        <Badge variant="ai">核心体验 · 双模模拟面试</Badge>
                                    </div>
                                    <h3 className="text-xl font-bold text-(--text)">
                                        文字深度追问 + 实时双向语音面试
                                    </h3>
                                    <p className="text-sm text-(--text-subtle) leading-relaxed">
                                        文字模式支持关联简历、JD 解析自定义维度、断点续答与历史题目去重；实时语音模式按「自我介绍
                                        → 技术考察 → 项目深挖 → HR 反问」分阶段推进，集成了 WebSocket 实时 ASR、流式
                                        LLM、句子级并发 TTS 与服务端 VAD 回声防护。
                                    </p>
                                </div>

                                <div className="grid grid-cols-2 sm:grid-cols-4 gap-2.5">
                                    {[
                                        {k: '面试模式', v: '文字 / 实时语音'},
                                        {k: '语音交互', v: 'VAD + 回声防护'},
                                        {k: '会话保障', v: '幂等 + 断点续答'},
                                        {k: '评估输出', v: '逐题点评 + PDF'},
                                    ].map((stat) => (
                                        <div
                                            key={stat.k}
                                            className="p-3 rounded-xl bg-(--surface)/90 border border-(--border)"
                                        >
                                            <div className="text-[11px] text-(--text-muted)">{stat.k}</div>
                                            <div className="text-xs font-semibold text-(--text) mt-1">{stat.v}</div>
                                        </div>
                                    ))}
                                </div>
                            </motion.div>

                            {/* 2. 简历管理与 AI 诊断 */}
                            <motion.div
                                {...fadeUpProps}
                                className="md:col-span-2 ui-card ui-card--surface flex flex-col justify-between gap-5"
                            >
                                <div className="space-y-3">
                                    <span
                                        className="w-9 h-9 rounded-xl bg-(--surface-sunken) border border-(--border) text-(--text) inline-flex items-center justify-center">
                                        <FileStack className="w-4 h-4"/>
                                    </span>
                                    <h3 className="text-lg font-bold text-(--text)">简历 AI 诊断与优化</h3>
                                    <p className="text-sm text-(--text-subtle) leading-relaxed">
                                        支持 PDF / DOCX / TXT / MD 多格式上传与内容哈希去重，异步生成多维评分与修改建议，一键导出
                                        PDF 报告并直通针对性模拟面试。
                                    </p>
                                </div>
                                <div className="flex flex-wrap gap-1.5">
                                    <Badge variant="neutral">多格式解析</Badge>
                                    <Badge variant="neutral">PDF 导出</Badge>
                                    <Badge variant="neutral">一键开面</Badge>
                                </div>
                            </motion.div>

                            {/* 3. 个人知识库与 RAG 问答助手 */}
                            <motion.div
                                {...fadeUpProps}
                                className="md:col-span-2 ui-card ui-card--surface flex flex-col justify-between gap-5"
                            >
                                <div className="space-y-3">
                                    <span
                                        className="w-9 h-9 rounded-xl bg-(--surface-sunken) border border-(--border) text-(--text) inline-flex items-center justify-center">
                                        <MessageSquare className="w-4 h-4"/>
                                    </span>
                                    <h3 className="text-lg font-bold text-(--text)">个人知识库 RAG 问答</h3>
                                    <p className="text-sm text-(--text-subtle) leading-relaxed">
                                        上传个人面经与学习文档自动分块向量化，支持多知识库联合检索、SSE 打字机流式输出、Markdown
                                        代码高亮与多会话置顶管理。
                                    </p>
                                </div>
                                <div className="flex flex-wrap gap-1.5">
                                    <Badge variant="neutral">联合检索</Badge>
                                    <Badge variant="neutral">SSE 流式</Badge>
                                    <Badge variant="neutral">长对话虚拟列表</Badge>
                                </div>
                            </motion.div>

                            {/* 4. 大卡：知识库异步出题与专项题库面试 */}
                            <motion.div
                                {...fadeUpProps}
                                className="md:col-span-4 ui-card ui-card--surface flex flex-col justify-between gap-6"
                            >
                                <div className="space-y-3 max-w-xl">
                                    <div className="flex items-center gap-2.5">
                                        <span
                                            className="w-9 h-9 rounded-xl bg-(--surface-sunken) border border-(--border) text-(--text) inline-flex items-center justify-center">
                                            <BookOpen className="w-4 h-4"/>
                                        </span>
                                        <Badge variant="neutral">学—问—考—评 闭环</Badge>
                                    </div>
                                    <h3 className="text-xl font-bold text-(--text)">
                                        知识库自动生成题库 & 专项模拟面试
                                    </h3>
                                    <p className="text-sm text-(--text-subtle) leading-relaxed">
                                        告别“笔记记完就吃灰”。系统从已向量化的个人知识库异步生成主问题、参考答案、关键点、评分标准与多轮追问；提供草稿
                                        / 启用 / 归档 / 失效状态流转及发起前严格容量校验矩阵，确保每场专项考核扎实有效。
                                    </p>
                                </div>

                                <div className="flex flex-wrap items-center gap-2 text-xs">
                                    <span
                                        className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full bg-(--surface-sunken) text-(--text-subtle)">
                                        <Database className="w-3.5 h-3.5"/>
                                        <span>私有文档向量化</span>
                                    </span>
                                    <span className="text-(--text-disabled)">→</span>
                                    <span
                                        className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full bg-(--surface-sunken) text-(--text-subtle)">
                                        <Sparkles className="w-3.5 h-3.5"/>
                                        <span>异步出题与追问编排</span>
                                    </span>
                                    <span className="text-(--text-disabled)">→</span>
                                    <span
                                        className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full bg-(--surface-sunken) text-(--text-subtle)">
                                        <ShieldCheck className="w-3.5 h-3.5"/>
                                        <span>容量矩阵校验 & 专项评估</span>
                                    </span>
                                </div>
                            </motion.div>

                            {/* 5. 面试日程管理 */}
                            <motion.div
                                {...fadeUpProps}
                                className="md:col-span-3 ui-card ui-card--surface flex flex-col justify-between gap-5"
                            >
                                <div className="space-y-3">
                                    <span
                                        className="w-9 h-9 rounded-xl bg-(--surface-sunken) border border-(--border) text-(--text) inline-flex items-center justify-center">
                                        <Calendar className="w-4 h-4"/>
                                    </span>
                                    <h3 className="text-lg font-bold text-(--text)">面试邀请解析与日历排期</h3>
                                    <p className="text-sm text-(--text-subtle) leading-relaxed">
                                        直接粘贴飞书、腾讯会议、Zoom 面试通知，规则 + AI
                                        双引擎自动提取公司、岗位、时间与会议链接；支持日/周/月日历拖拽排期与待面试/已完成/改期状态流转。
                                    </p>
                                </div>
                                <div className="flex flex-wrap gap-1.5">
                                    <Badge variant="neutral">飞书 / 腾讯会议 / Zoom</Badge>
                                    <Badge variant="neutral">拖拽改期</Badge>
                                    <Badge variant="neutral">状态自动流转</Badge>
                                </div>
                            </motion.div>

                            {/* 6. 多模型 AI 配置中心 */}
                            <motion.div
                                {...fadeUpProps}
                                className="md:col-span-3 ui-card ui-card--surface flex flex-col justify-between gap-5"
                            >
                                <div className="space-y-3">
                                    <span
                                        className="w-9 h-9 rounded-xl bg-(--surface-sunken) border border-(--border) text-(--text) inline-flex items-center justify-center">
                                        <Sliders className="w-4 h-4"/>
                                    </span>
                                    <h3 className="text-lg font-bold text-(--text)">AI 配置中心与 BYOK 自由调度</h3>
                                    <p className="text-sm text-(--text-subtle) leading-relaxed">
                                        按对话（CHAT）、向量（EMBEDDING）、语音识别（ASR）与语音合成（TTS）四大能力独立切换生效模型；既支持系统兜底开箱即用，也支持配置私有供应商与在线连通性测试。
                                    </p>
                                </div>
                                <div className="flex flex-wrap gap-1.5">
                                    <Badge variant="neutral">CHAT / EMBEDDING</Badge>
                                    <Badge variant="neutral">ASR / TTS</Badge>
                                    <Badge variant="neutral">一键连通性测试</Badge>
                                </div>
                            </motion.div>
                        </div>
                    </div>
                </section>

                {/* ==================== 三步备考闭环 ==================== */}
                <section id="workflow"
                         className="scroll-mt-20 py-20 sm:py-24 border-t border-(--border-color-subtle) bg-(--surface)">
                    <div className="mx-auto max-w-(--container-page) px-4 sm:px-6 lg:px-8">
                        <motion.div {...fadeUpProps} className="max-w-2xl space-y-3 mb-12">
                            <Badge variant="neutral">全链路备考节奏</Badge>
                            <h2 className="text-2xl sm:text-3xl font-bold tracking-tight text-(--text)">
                                三步跑通你的个人面试增长飞轮
                            </h2>
                            <p className="text-sm sm:text-base text-(--text-subtle) leading-relaxed">
                                把盲目刷题转变为“定位短板 → 定向演练 → 量化复盘”的可持续备考流程。
                            </p>
                        </motion.div>

                        <div className="grid grid-cols-1 md:grid-cols-3 gap-6">
                            {WORKFLOW_STEPS.map((item, idx) => (
                                <motion.div
                                    key={item.step}
                                    initial={{opacity: 0, y: 18}}
                                    whileInView={{opacity: 1, y: 0}}
                                    viewport={{once: true, amount: 0.2}}
                                    transition={{duration: 0.4, delay: idx * 0.08, ease: [0.32, 0.72, 0, 1]}}
                                    className="rounded-[20px] p-6 border border-(--border) bg-(--bg) flex flex-col justify-between gap-6"
                                >
                                    <div className="space-y-4">
                                        <div
                                            className="inline-flex items-center justify-center w-10 h-10 rounded-full bg-(--surface) border border-(--border) font-mono text-sm font-bold text-(--text)">
                                            {item.step}
                                        </div>
                                        <h3 className="text-lg font-bold text-(--text)">{item.title}</h3>
                                        <p className="text-sm text-(--text-subtle) leading-relaxed">
                                            {item.description}
                                        </p>
                                    </div>

                                    <div className="pt-4 border-t border-(--border-color-subtle) flex flex-wrap gap-2">
                                        {item.chips.map((chip) => (
                                            <span
                                                key={chip}
                                                className="px-2.5 py-1 rounded-full text-xs font-medium bg-(--surface) border border-(--border) text-(--text-subtle)"
                                            >
                                                {chip}
                                            </span>
                                        ))}
                                    </div>
                                </motion.div>
                            ))}
                        </div>
                    </div>
                </section>

                {/* ==================== 岗位与 Skill 矩阵 ==================== */}
                <SkillMatrixSection/>

                {/* ==================== 隐私、安全与工程底座 ==================== */}
                <section id="architecture"
                         className="scroll-mt-20 py-20 sm:py-24 border-t border-(--border-color-subtle) bg-(--surface)">
                    <div className="mx-auto max-w-(--container-page) px-4 sm:px-6 lg:px-8">
                        <motion.div {...fadeUpProps} className="max-w-2xl space-y-3 mb-12">
                            <Badge variant="neutral">隐私与工程基线</Badge>
                            <h2 className="text-2xl sm:text-3xl font-bold tracking-tight text-(--text)">
                                为严肃备考打造的私有隔离与高可用底座
                            </h2>
                            <p className="text-sm sm:text-base text-(--text-subtle) leading-relaxed">
                                简历、面经和私有 API Key 都属于核心敏感资产。IntGuide 从认证、存储到异步任务调度全链路保障安全与稳定。
                            </p>
                        </motion.div>

                        <div className="grid grid-cols-1 md:grid-cols-3 gap-5">
                            {ARCHITECTURE_PILLARS.map((pillar) => {
                                const Icon = pillar.icon;
                                return (
                                    <motion.div
                                        key={pillar.title}
                                        {...fadeUpProps}
                                        className="rounded-[20px] p-6 border border-(--border) bg-(--bg) space-y-3.5"
                                    >
                                        <span
                                            className="w-10 h-10 rounded-xl bg-(--surface) border border-(--border) text-(--text) inline-flex items-center justify-center">
                                            <Icon className="w-4 h-4"/>
                                        </span>
                                        <h3 className="text-base font-bold text-(--text)">{pillar.title}</h3>
                                        <p className="text-sm text-(--text-subtle) leading-relaxed">
                                            {pillar.description}
                                        </p>
                                    </motion.div>
                                );
                            })}
                        </div>
                    </div>
                </section>

                {/* ==================== 底部转化 CTA ==================== */}
                <section className="py-20 sm:py-24 border-t border-(--border-color-subtle)">
                    <div className="mx-auto max-w-(--container-page) px-4 sm:px-6 lg:px-8">
                        <motion.div
                            {...fadeUpProps}
                            className="ui-card ui-card--ai p-8 sm:p-12 text-center relative overflow-hidden"
                        >
                            <img
                                src={ctaBg}
                                alt=""
                                aria-hidden="true"
                                loading="lazy"
                                className="pointer-events-none absolute inset-0 h-full w-full object-cover object-center opacity-55 dark:opacity-15"
                            />
                            <div
                                aria-hidden="true"
                                className="pointer-events-none absolute -top-24 left-1/2 -translate-x-1/2 w-120 h-48 rounded-full opacity-20 blur-3xl"
                                style={{background: 'var(--gradient-ai)'}}
                            />

                            <div className="relative mx-auto max-w-2xl space-y-5">
                                <div
                                    className="inline-flex items-center gap-2 px-3 py-1 rounded-full bg-(--surface-sunken) border border-(--border) text-xs font-medium text-(--text-subtle)">
                                    <Cpu className="w-3.5 h-3.5"/>
                                    <span>注册即享独立个人工作台</span>
                                </div>

                                <h2 className="text-2xl sm:text-4xl font-bold tracking-tight text-(--text)">
                                    准备好迎接下一场面试了吗？
                                </h2>

                                <p className="text-sm sm:text-base text-(--text-subtle) leading-relaxed">
                                    上传第一份简历或知识库笔记，3 分钟内开启你的 1v1 文字 / 实时语音模拟面试与结构化复盘。
                                </p>

                                <div className="pt-2 flex flex-wrap items-center justify-center gap-3">
                                    <Link to={primaryCtaTo}>
                                        <Button variant="ai" size="lg">
                                            <Sparkles className="w-4 h-4"/>
                                            <span>{isAuthenticated ? '进入工作台' : '立即免费注册'}</span>
                                            <ArrowRight className="w-4 h-4"/>
                                        </Button>
                                    </Link>
                                    {!isAuthenticated && (
                                        <Link to={ROUTES.login}>
                                            <Button variant="secondary" size="lg">
                                                <span>已有账号，直接登录</span>
                                            </Button>
                                        </Link>
                                    )}
                                </div>
                            </div>
                        </motion.div>
                    </div>
                </section>
            </main>

            {/* ==================== 极简 Footer ==================== */}
            <footer className="border-t border-(--border) bg-(--surface)">
                <div
                    className="mx-auto max-w-(--container-page) px-4 sm:px-6 lg:px-8 py-8 flex flex-col sm:flex-row items-center justify-between gap-4 text-xs text-(--text-muted)">
                    <div className="inline-flex items-center gap-2.5">
                        <span
                            aria-hidden="true"
                            className="w-2.5 h-2.5 rounded-full shrink-0"
                            style={{background: 'var(--gradient-ai)'}}
                        />
                        <span className="font-semibold text-sm text-(--text)">IntGuide</span>
                        <span>· 全流程智能 AI 面试准备平台</span>
                    </div>

                    <div className="flex flex-wrap items-center gap-5">
                        <a href="#features" className="hover:text-(--text) transition-colors">核心能力</a>
                        <a href="#workflow" className="hover:text-(--text) transition-colors">备考闭环</a>
                        <a href="#skills" className="hover:text-(--text) transition-colors">岗位方向</a>
                        <Link
                            to={isAuthenticated ? ROUTES.home : ROUTES.login}
                            className="hover:text-(--text) transition-colors"
                        >
                            {isAuthenticated ? '工作台' : '登录 / 注册'}
                        </Link>
                    </div>

                    <div className="font-mono">© {new Date().getFullYear()} IntGuide</div>
                </div>
            </footer>
        </div>
    );
}
