import {useState} from 'react';
import {Link} from 'react-router-dom';
import {ArrowRight, Sparkles} from 'lucide-react';
import {ROUTES} from '../../constants/routes';
import {useAuth} from '../../context/AuthContext';
import {Badge, Button} from '../ui';

interface SkillTrack {
    id: string;
    name: string;
    tag: string;
    focus: string[];
    samplePrompt: string;
}

const SKILL_TRACKS: SkillTrack[] = [
    {
        id: 'java-backend',
        name: 'Java 后端开发',
        tag: 'java-backend',
        focus: ['JVM 与并发编程', 'MySQL 索引与事务', 'Redis 缓存架构', 'Spring 生态底层'],
        samplePrompt: '围绕高并发场景下的缓存一致性、事务隔离级别与线程池调优展开逐层追问。',
    },
    {
        id: 'ali-backend',
        name: '阿里系后端专项',
        tag: 'ali-backend',
        focus: ['分布式事务与中间件', '高可用稳定性治理', '复杂业务建模', '线上故障排查'],
        samplePrompt: '聚焦大促流量峰值、限流降级、多活容灾以及项目架构权衡的深度复盘。',
    },
    {
        id: 'bytedance-backend',
        name: '字节系后端专项',
        tag: 'bytedance-backend',
        focus: ['底层网络与操作系统', '微服务与 RPC 性能', '高频手撕算法', '亿级流量存储设计'],
        samplePrompt: '高频深入计网/OS 细节，结合实际吞吐指标考察微服务治理与代码工程能力。',
    },
    {
        id: 'java-backend-tencent',
        name: '腾讯系后端专项',
        tag: 'java-backend-tencent',
        focus: ['海量连接与即时通讯', '存储引擎与分库分表', '服务容错与监控', '工程实践深度'],
        samplePrompt: '侧重底层原理扎实度、长连接高并发处理与真实线上问题的系统化拆解。',
    },
    {
        id: 'frontend',
        name: '大前端工程',
        tag: 'frontend',
        focus: ['React / Vue 渲染原理', '浏览器事件循环与性能', 'TypeScript 类型工程', '前端架构与状态管理'],
        samplePrompt: '覆盖虚拟 DOM 调度、首屏加载优化、复杂交互状态设计与跨端构建实践。',
    },
    {
        id: 'python-backend',
        name: 'Python 后端服务',
        tag: 'python-backend',
        focus: ['异步 IO 与协程模型', 'FastAPI / Django 架构', 'GIL 与多进程并发', '数据处理与任务队列'],
        samplePrompt: '深入 Python 运行时机制、异步高并发服务设计与数据密集型接口调优。',
    },
    {
        id: 'algorithm',
        name: '算法与数据结构',
        tag: 'algorithm',
        focus: ['动态规划与贪心', '图论与树形结构', '滑动窗口与双指针', '时间空间复杂度权衡'],
        samplePrompt: '考察问题抽象建模、边界条件枚举及从暴力解到最优解的演进推导。',
    },
    {
        id: 'system-design',
        name: '系统设计',
        tag: 'system-design',
        focus: ['短链 / Feed 流 / 秒杀', '一致性哈希与分片', '异步解耦与削峰填谷', '容量估算与 SLA 权衡'],
        samplePrompt: '从需求澄清、容量预估到核心架构演进与瓶颈单点消除的端到端架构演练。',
    },
    {
        id: 'test-development',
        name: '测试开发',
        tag: 'test-development',
        focus: ['自动化测试框架', '全链路压测与性能', '质量保障体系', 'CI/CD 与精准测试'],
        samplePrompt: '围绕高复杂系统的测试策略设计、稳定性演练平台与缺陷左移实践展开。',
    },
    {
        id: 'ai-agent-dev',
        name: 'AI Agent 应用开发',
        tag: 'ai-agent-dev',
        focus: ['RAG 检索与重排', 'Tool Calling 与编排', '上下文与记忆管理', '评测体系与防注入'],
        samplePrompt: '深入大模型应用工程、多步 Agent 规划容错、流式交互与评估闭环设计。',
    },
];

export default function SkillMatrixSection() {
    const {status} = useAuth();
    const [selectedId, setSelectedId] = useState<string>(SKILL_TRACKS[0].id);
    const activeTrack = SKILL_TRACKS.find((item) => item.id === selectedId) ?? SKILL_TRACKS[0];
    const targetPath = status === 'authenticated' ? '/interview-hub' : `${ROUTES.login}?mode=register`;

    return (
        <section id="skills" className="py-20 sm:py-24 border-t border-(--border-color-subtle)">
            <div className="mx-auto max-w-(--container-page) px-4 sm:px-6 lg:px-8">
                <div className="max-w-2xl space-y-3 mb-10">
                    <Badge variant="neutral">10+ 专项 Skill & 任意岗位 JD 解析</Badge>
                    <h2 className="text-2xl sm:text-3xl font-bold tracking-tight text-(--text)">
                        不止通用问答，贴合目标岗位的考察节奏
                    </h2>
                    <p className="text-sm sm:text-base text-(--text-subtle) leading-relaxed">
                        内置 10 个高频研发与 AI 方向 Skill 模板；若目标岗位更细分，直接粘贴岗位 JD 文本，AI 自动解析考察维度并定制专属题纲。
                    </p>
                </div>

                <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
                    {/* 左侧 Skill 选择胶囊矩阵 */}
                    <div className="lg:col-span-7 flex flex-wrap gap-2.5">
                        {SKILL_TRACKS.map((track) => {
                            const selected = track.id === activeTrack.id;
                            return (
                                <button
                                    key={track.id}
                                    type="button"
                                    onClick={() => setSelectedId(track.id)}
                                    className={[
                                        'px-4 py-2.5 rounded-full text-sm font-medium border transition-all cursor-pointer',
                                        selected
                                            ? 'bg-(--primary) text-(--on-primary) border-(--primary) shadow-xs'
                                            : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text) hover:border-(--border-color-strong)',
                                    ].join(' ')}
                                >
                                    {track.name}
                                </button>
                            );
                        })}

                        <div className="w-full mt-2 p-4 rounded-2xl border border-dashed border-(--border-color-strong) bg-(--surface)/70 flex flex-wrap items-center justify-between gap-3">
                            <div className="flex items-center gap-2.5">
                                <span
                                    className="w-7 h-7 rounded-full inline-flex items-center justify-center text-white shrink-0"
                                    style={{background: 'var(--gradient-ai)'}}
                                >
                                    <Sparkles className="w-3.5 h-3.5"/>
                                </span>
                                <div>
                                    <div className="text-sm font-semibold text-(--text)">自定义 JD 岗位解析</div>
                                    <div className="text-xs text-(--text-muted)">
                                        粘贴任意招聘 JD，自动提取技能分类、难度梯度与追问方向
                                    </div>
                                </div>
                            </div>
                            <Link
                                to={targetPath}
                                className="inline-flex items-center gap-1 text-xs font-semibold text-(--text) hover:opacity-75 transition-opacity"
                            >
                                <span>立即尝试</span>
                                <ArrowRight className="w-3.5 h-3.5"/>
                            </Link>
                        </div>
                    </div>

                    {/* 右侧当前方向详情卡片 */}
                    <div className="lg:col-span-5 ui-card ui-card--elevated space-y-5">
                        <div className="flex items-start justify-between gap-3">
                            <div>
                                <div className="text-xs font-mono text-(--text-muted)">{activeTrack.tag}</div>
                                <h3 className="text-lg font-bold text-(--text) mt-1">{activeTrack.name}</h3>
                            </div>
                            <Badge variant="ai">文字 + 语音双模</Badge>
                        </div>

                        <p className="text-sm leading-relaxed text-(--text-subtle)">
                            {activeTrack.samplePrompt}
                        </p>

                        <div className="space-y-2">
                            <div className="text-xs font-medium text-(--text-muted)">核心考察模块</div>
                            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                                {activeTrack.focus.map((item) => (
                                    <div
                                        key={item}
                                        className="px-3 py-2 rounded-xl bg-(--surface-sunken) text-xs font-medium text-(--text)"
                                    >
                                        {item}
                                    </div>
                                ))}
                            </div>
                        </div>

                        <div className="pt-2">
                            <Link to={targetPath}>
                                <Button variant="primary" fullWidth>
                                    <span>开始 {activeTrack.name} 模拟面试</span>
                                    <ArrowRight className="w-4 h-4"/>
                                </Button>
                            </Link>
                        </div>
                    </div>
                </div>
            </div>
        </section>
    );
}
