package interview.guide.modules.voiceinterview.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 语音面试模块配置属性，绑定 {@code app.voice-interview.*}。
 *
 * <p>字段为 camelCase，对应 YAML 的 kebab-case（如 {@code aiQuestionMaxChars} →
 * {@code ai-question-max-chars}），修改字段名等同于修改配置键，需同步 {@code application.yml}
 * 与部署环境变量。
 *
 * <p>配置分层：{@code application.yml} 写默认值并用 {@code ${ENV:default}} 占位，实际值由
 * {@code .env} / 环境变量覆盖；{@code qwen} 段还支持运行期通过管理端修改后回写 YAML 并热更新
 * {@code QwenAsrService} / {@code QwenTtsService}。
 */
@Data
@Component
@Validated
@ConfigurationProperties(prefix = "app.voice-interview")
public class VoiceInterviewProperties {

    /** 四个面试阶段（intro / tech / project / hr）的时长与题量约束。 */
    private PhaseConfig phase = new PhaseConfig();

    /** 通义千问实时语音（ASR 识别 + TTS 合成）连接参数，支持管理端热更新。 */
    private QwenConfig qwen = new QwenConfig();

    /** 开场白模板，按会话的 skillId 选择，见 {@link OpeningConfig}。 */
    private OpeningConfig opening = new OpeningConfig();

    /** 上下文压缩（历史裁剪 + 增量摘要）策略，含跨字段一致性校验。 */
    @Valid
    private ContextCompressionConfig contextCompression = new ContextCompressionConfig();

    /**
     * 单轮面试官回复最大字符数，超出时截断到最近的句子边界，避免语音念到一半断句。
     * 实现侧有下限保护（不小于 80），防止配置过小导致回复被截成残句。
     */
    private int aiQuestionMaxChars = 120;
    /**
     * 是否启用 LLM 流式文本下发：开启后先把文本增量推给前端、再逐句合成语音，降低首字等待时延；
     * 关闭后需等整段文本生成完才下发文本与音频。
     */
    private boolean llmStreamingEnabled = true;
    /**
     * 流式文本最小推送间隔（毫秒），实现侧下限 80；值越小越实时，但 WebSocket 帧更密、前端重排更频繁。
     */
    private int aiStreamPushIntervalMs = 180;
    /**
     * 流式文本单次推送的最小增量字符数，实现侧下限 4；用于合并过碎片段，避免一字一帧。
     */
    private int aiStreamMinCharsDelta = 12;
    /**
     * 每会话允许的并发 TTS 合成调用上限（即信号量许可数，实现侧下限 1）。
     * 调大可加快首段语音产出，但会同时占用更多 DashScope WebSocket 连接。
     */
    private int maxConcurrentTtsPerSession = 3;
    /**
     * 是否启用分块音频推送：每句 TTS 合成完成即推送该句音频，不等整轮全部合成完；
     * 关闭后退化为整轮音频合成完毕再一次性下发。
     */
    private boolean chunkedAudioEnabled = true;
    /**
     * 单句 TTS 合成超时（秒），实现侧下限 5。超时只丢弃该句，用已成功的句子拼合音频，
     * 避免一句话卡住拖垮整轮播放。
     */
    private int ttsTimeoutSeconds = 8;
    /**
     * TTS WebSocket 建连超时（秒），实现侧下限 1。应小于 {@link #ttsTimeoutSeconds}，
     * 否则 SDK 握手挂死会吃掉整句的合成预算。
     */
    private int ttsConnectTimeoutSeconds = 5;
    /**
     * 是否在应用启动时预热开场白音频缓存：会按 {@code skill-questions} 全部模板加两套兜底模板
     * 逐条发起云端 TTS。默认关闭，避免启动即产生 TTS 调用与计费。
     */
    private boolean openingAudioWarmupEnabled = false;

    /**
     * 四个面试阶段的时长/题量约束，键名与 {@code InterviewPhase} 枚举一一对应。
     *
     * <p>时长单位为分钟、题量单位为「提问个数」。阶段推进判定见
     * {@code VoiceInterviewService#shouldTransitionToNextPhase}：
     * 达到 {@code maxDuration} 强制切换；达到 {@code maxQuestions}，或同时满足
     * 「{@code suggestedDuration} + {@code minQuestions}」时建议切换。
     */
    @Data
    public static class PhaseConfig {
        /** 自我介绍阶段：时长偏短，用于破冰并收集候选人背景。 */
        private DurationConfig intro = new DurationConfig(3, 5, 8, 2, 5);
        /** 技术基础阶段：单阶段耗时最长，题量上限也最高。 */
        private DurationConfig tech = new DurationConfig(8, 10, 15, 3, 8);
        /** 项目深挖阶段：题量少但单题追问链路长。 */
        private DurationConfig project = new DurationConfig(8, 10, 15, 2, 5);
        /** HR 阶段：收尾与动机类问题。 */
        private DurationConfig hr = new DurationConfig(3, 5, 8, 2, 5);
    }

    /**
     * 单个面试阶段的时长与题量约束。
     *
     * <p>构造参数顺序必须与字段声明顺序一致：
     * {@code (minDuration, suggestedDuration, maxDuration, minQuestions, maxQuestions)}，
     * 各阶段默认值通过该构造器以位置参数写入，改顺序会静默错位。
     */
    @Data
    public static class DurationConfig {
        /** 阶段最短时长（分钟），仅用于展示与判定，不作为强制切换条件。 */
        private int minDuration;
        /** 建议时长（分钟），与 {@code minQuestions} 同时满足时触发「建议切换」。 */
        private int suggestedDuration;
        /** 最长时长（分钟），到达后强制切换到下一阶段。 */
        private int maxDuration;
        /** 阶段最少提问数，与 {@code suggestedDuration} 配合判断信息量是否足够。 */
        private int minQuestions;
        /** 阶段最多提问数，到达后建议切换，防止单阶段无限追问。 */
        private int maxQuestions;

        public DurationConfig(int min, int suggested, int max, int minQ, int maxQ) {
            this.minDuration = min;
            this.suggestedDuration = suggested;
            this.maxDuration = max;
            this.minQuestions = minQ;
            this.maxQuestions = maxQ;
        }
    }

    /** 通义千问实时语音能力配置：{@code asr} 负责识别，{@code tts} 负责合成。 */
    @Data
    public static class QwenConfig {
        private AsrConfig asr = new AsrConfig();
        private QwenTtsConfig tts = new QwenTtsConfig();
    }

    /**
     * 实时语音识别（ASR）连接与会话参数，由 {@code QwenAsrService} 在构造/热更新时读取。
     * 修改后需重启或走管理端热更新，已建立的长连接不会自动重连。
     */
    @Data
    public static class AsrConfig {
        /** DashScope 实时语音 WebSocket 端点。 */
        private String url = "wss://dashscope.aliyuncs.com/api-ws/v1/realtime";
        /** 服务端 ASR 模型名。 */
        private String model = "qwen3-asr-flash-realtime";
        /** 百炼 API Key，来自环境变量 {@code AI_BAILIAN_API_KEY}，不得写死在仓库里。 */
        private String apiKey;
        /** 识别语种，{@code zh} 表示中文。 */
        private String language = "zh";
        /** 上行音频编码；PCM 裸流便于与服务端 VAD 对齐，无需解压。 */
        private String format = "pcm";
        /** 上行采样率（Hz），必须与前端采集参数一致，否则音调/识别率异常。 */
        private int sampleRate = 16000;
        /** 是否启用服务端 VAD 自动断句；关闭后需由前端显式发送句子结束信号。 */
        private boolean enableTurnDetection = true;
        /** 断句策略，{@code server_vad} 表示由服务端依据静音自动切句。 */
        private String turnDetectionType = "server_vad";
        /** VAD 语音判定阈值，{@code 0.0} 表示沿用模型默认灵敏度。 */
        private float turnDetectionThreshold = 0.0f;
        /**
         * 尾部静音达到该时长（毫秒）即判定一句结束。中文面试思考停顿常见 2~3 秒，
         * 线上配置为 2000 以避免句中切段；此处类内默认值会被 YAML 覆盖。
         */
        private int turnDetectionSilenceDurationMs = 1000;
    }

    /**
     * 语音合成（TTS）参数，由 {@code QwenTtsService} 在构造/热更新时读取，音色列表见
     * <a href="https://help.aliyun.com/zh/model-studio/qwen-tts-realtime">Qwen TTS Realtime 文档</a>。
     */
    @Data
    public static class QwenTtsConfig {
        /**
         * TTS WebSocket 端点，SDK 会自动追加 {@code ?model=xxx}。留空则用 SDK 默认公网地址
         * {@code wss://dashscope.aliyuncs.com/api-ws/v1/realtime}；走私有 MaaS 工作区时必须显式指定，
         * 否则会连到公网端点并以 401/403 握手失败。
         */
        private String url;
        /**
         * TTS 模型名。必须是 Qwen3-TTS 实时系列（{@code qwen3-tts-flash-realtime} 及其快照版本），
         * 由 {@code QwenTtsRealtime} 客户端按 session.update + input_text_buffer.commit 协议调用。
         * 注意 {@code qwen-audio-3.1-tts-flash}、{@code cosyvoice-*}、{@code sambert-*} 走的是另一套
         * Qwen-Audio-TTS / SpeechSynthesizer API（{@code /api-ws/v1/inference}），填在这里只会连接成功但永远收不到音频。
         */
        private String model = "qwen3-tts-flash-realtime";
        /** 百炼 API Key，来自环境变量 {@code DASHSCOPE_API_KEY}。 */
        private String apiKey;
        /** 音色名，如 {@code Cherry}。 */
        private String voice = "Cherry";
        /** 下行音频编码，PCM 便于直接转 WAV 或推流。 */
        private String format = "pcm";
        /** 下行采样率（Hz），通常高于 ASR 的 16000 以保证播报音质。 */
        private int sampleRate = 24000;
        /** 合成模式，{@code commit} 表示追加文本后显式 commit 才触发合成，便于按句控制。 */
        private String mode = "commit";
        /** 语言类型，影响多音字与语调处理。 */
        private String languageType = "Chinese";
        /** 语速倍率，{@code 1.0} 为原速。 */
        private float speechRate = 1.0f;
        /** 音量，取值 0~100。 */
        private int volume = 60;
    }

    /**
     * 开场白模板配置。选择顺序由 {@code VoiceInterviewWebSocketHandler#buildOpeningQuestion} 决定：
     * 先按会话 skillId 精确命中 {@code skillQuestions}；未命中则在 {@code algorithmSkills} 中查找，
     * 命中则用 {@code algorithmQuestion}；否则回退到 {@code backendQuestion}；
     * 对应模板为空时再退回 Handler 内置常量。
     */
    @Data
    public static class OpeningConfig {
        /** skillId → 开场白模板，实际模板主要在 {@code voice-interview-opening.yml} 中维护。 */
        private Map<String, String> skillQuestions = new LinkedHashMap<>();
        /** 使用算法热身题开场白的技能 ID 集合，仅在 {@code skillQuestions} 未命中时参与判断。 */
        private List<String> algorithmSkills = List.of("bytedance-backend", "algorithm");
        /** 算法类技能的开场白模板（要求口述思路，不写代码）。 */
        private String algorithmQuestion =
            "你好，我是本场面试官。先做一道算法与数据结构热身题：请你从“哈希表/堆/栈/队列/树/图”里选两个，结合一道你熟悉的题，口述“为什么选这个结构、核心步骤、时间复杂度、空间复杂度、边界条件与反例”。本场不需要写代码，重点看你的思路和取舍。";
        /** 工程/后端类技能的开场白模板，也是最终的模板兜底。 */
        private String backendQuestion =
            "你好，我是本场面试官。第一个问题：请用 1 分钟介绍一个你深度参与的项目，按三点回答：业务目标、你负责的核心模块、核心技术栈。说完我会立刻追问一个关键技术决策。";
    }

    /**
     * 上下文压缩配置：把「早期轮次摘要 + 最近窗口原文」压进固定字符预算，控制每轮 Prompt 体积。
     * 本段字段带 {@code @Min}/{@code @AssertTrue} 校验，配置非法时应用启动即失败（fail-fast）。
     */
    @Data
    public static class ContextCompressionConfig {
        /**
         * 是否启用上下文压缩。{@code enabled=false} 是唯一关闭方式：直接返回全量历史，仅用于本地排查。
         * {@code enabled=true} 时无论何种 {@link Mode} 都执行字符硬预算。
         */
        private boolean enabled = true;
        /**
         * 压缩模式：{@code NONE} 不摘要不裁窗口但仍有字符硬预算；{@code WINDOW} 仅窗口 + 字符硬预算；
         * {@code SUMMARY} 摘要 + 窗口 + 字符硬预算（生产默认）。
         */
        private Mode mode = Mode.SUMMARY;
        /**
         * 保留的最近轮次数量（滑动窗口大小），单位「轮」（一问一答计一轮）。
         * 注意：{@code SUMMARY} 模式在两次摘要批次之间最多保留
         * {@code windowSize + summaryBatchSize - 1} 轮，轮数有界；
         * Prompt 的最终硬上限仍由 {@code maxHistoryChars} 字符预算保证。
         */
        @Min(value = 1, message = "windowSize 必须大于等于 1")
        private int windowSize = 20;
        /**
         * 早期轮次每累计该数量，触发一次增量摘要合并，用于降低 LLM 摘要调用频率。
         * 值越大摘要调用越少，但早期信息保留得越粗。
         */
        @Min(value = 1, message = "summaryBatchSize 必须大于等于 1")
        private int summaryBatchSize = 10;
        /**
         * 历史总字符预算：摘要字符数 + 近期历史格式化后字符数 ≤ {@code maxHistoryChars}。
         */
        @Min(value = 1, message = "maxHistoryChars 必须大于 0")
        private int maxHistoryChars = 12000;
        /**
         * 摘要字符上限：摘要长度 ≤ {@code maxSummaryChars}，超出时从尾部截断（保留较早信息）。
         */
        @Min(value = 0, message = "maxSummaryChars 不能为负数")
        private int maxSummaryChars = 4000;

        /**
         * 摘要占满上限后必须给近期原文留出空间，否则压缩后只剩摘要。
         */
        @AssertTrue(message = "maxHistoryChars 必须大于等于 maxSummaryChars")
        public boolean isBudgetConsistent() {
            return maxHistoryChars >= maxSummaryChars;
        }

        /**
         * {@code SUMMARY} 模式依赖摘要，摘要上限必须为正数。
         */
        @AssertTrue(message = "SUMMARY 模式下 maxSummaryChars 必须大于 0")
        public boolean isSummaryBudgetPositive() {
            return mode != Mode.SUMMARY || maxSummaryChars > 0;
        }
    }

    /**
     * 上下文压缩策略。
     *
     * <ul>
     *   <li>{@link #NONE}：不摘要、不裁窗口，仍有字符硬预算，仅本地排查用。</li>
     *   <li>{@link #WINDOW}：只保留最近若干轮原文，不调用 LLM 摘要。</li>
     *   <li>{@link #SUMMARY}：窗口 + 早期轮次增量摘要，生产默认。</li>
     * </ul>
     */
    public enum Mode {
        /** 不摘要不裁窗口，仅保留字符硬预算。 */
        NONE,
        /** 只做滑动窗口裁剪。 */
        WINDOW,
        /** 窗口 + 增量摘要，信息保留最完整。 */
        SUMMARY
    }
}
