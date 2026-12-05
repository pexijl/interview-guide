package com.manbo.infrastructure.ai.stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

@DisplayName("流式断句与语音文本归一化")
class SentenceStreamSplitterTest {

    private static final int NO_TOKEN_EMIT_INTERVAL_MS = 10_000;
    private static final int LARGE_MAX_CHARS = 500;

    private final SentenceStreamSplitter splitter = new SentenceStreamSplitter();

    // ==================== 逐句回调 ====================

    @Test
    @DisplayName("TC-01 句末标点触发逐句回调，流结束后补发尾句")
    void tc01_sentencesEmittedPerToken() {
        List<String> sentences = new ArrayList<>();

        String result = splitter.consumeStream(
                Flux.just("你好。", "今天天气不错！", "我们下次再见"),
                NO_TOKEN_EMIT_INTERVAL_MS, 4, LARGE_MAX_CHARS, null, sentences::add);

        assertThat(sentences).containsExactly("你好。", "今天天气不错！", "我们下次再见");
        assertThat(result).isEqualTo("你好。今天天气不错！我们下次再见");
    }

    @Test
    @DisplayName("TC-02 单个 token 内的多句不会拆分，一次回调整段")
    void tc02_multipleSentencesInOneToken() {
        List<String> sentences = new ArrayList<>();

        splitter.consumeStream(Flux.just("第一句。第二句。"), NO_TOKEN_EMIT_INTERVAL_MS, 4,
                LARGE_MAX_CHARS, null, sentences::add);

        assertThat(sentences).containsExactly("第一句。第二句。");
    }

    @Test
    @DisplayName("TC-03 半角标点（. ! ? ;）同样触发断句")
    void tc03_halfWidthPunctuation() {
        List<String> sentences = new ArrayList<>();

        splitter.consumeStream(Flux.just("Hello world.", "How are you?", "ok;"),
                NO_TOKEN_EMIT_INTERVAL_MS, 4, LARGE_MAX_CHARS, null, sentences::add);

        assertThat(sentences).containsExactly("Hello world.", "How are you?", "ok;");
    }

    @Test
    @DisplayName("TC-04 归一化后无新增内容时不重复回调")
    void tc04_noDuplicateSentenceWhenNothingNew() {
        List<String> sentences = new ArrayList<>();

        splitter.consumeStream(Flux.just("你好。", "**", "  "), NO_TOKEN_EMIT_INTERVAL_MS, 4,
                LARGE_MAX_CHARS, null, sentences::add);

        assertThat(sentences).containsExactly("你好。");
    }

    @Test
    @DisplayName("TC-05 空字符串 token 被忽略")
    void tc05_emptyTokensIgnored() {
        List<String> sentences = new ArrayList<>();

        String result = splitter.consumeStream(Flux.just("", "你好。", ""), NO_TOKEN_EMIT_INTERVAL_MS, 4,
                LARGE_MAX_CHARS, null, sentences::add);

        assertThat(sentences).containsExactly("你好。");
        assertThat(result).isEqualTo("你好。");
    }

    @Test
    @DisplayName("TC-06 onSentence 为 null 时不抛异常并返回完整文本")
    void tc06_nullSentenceConsumer() {
        assertThatCode(() -> splitter.consumeStream(Flux.just("你好。", "再见"),
                NO_TOKEN_EMIT_INTERVAL_MS, 4, LARGE_MAX_CHARS, null, null))
                .doesNotThrowAnyException();

        assertThat(splitter.consumeStream(Flux.just("你好。", "再见"),
                NO_TOKEN_EMIT_INTERVAL_MS, 4, LARGE_MAX_CHARS, null, null))
                .isEqualTo("你好。再见");
    }

    @Test
    @DisplayName("TC-07 onToken 为 null 时仅触发句子回调")
    void tc07_nullTokenConsumer() {
        List<String> sentences = new ArrayList<>();

        String result = splitter.consumeStream(Flux.just("你好。", "再见"), NO_TOKEN_EMIT_INTERVAL_MS, 4,
                LARGE_MAX_CHARS, null, sentences::add);

        assertThat(sentences).containsExactly("你好。", "再见");
        assertThat(result).isEqualTo("你好。再见");
    }

    @Test
    @DisplayName("TC-08 空流返回兜底文案，无句子回调")
    void tc08_emptyFlux() {
        List<String> sentences = new ArrayList<>();
        List<String> tokens = new ArrayList<>();

        String result = splitter.consumeStream(Flux.empty(), NO_TOKEN_EMIT_INTERVAL_MS, 4,
                LARGE_MAX_CHARS, tokens::add, sentences::add);

        assertThat(result).isEqualTo("请继续。");
        assertThat(sentences).isEmpty();
        assertThat(tokens).containsExactly("请继续。");
    }

    @Test
    @DisplayName("TC-09 流式内容中的 Markdown 被清洗后再回调")
    void tc09_markdownCleanedInCallbacks() {
        List<String> sentences = new ArrayList<>();

        String result = splitter.consumeStream(Flux.just("**加粗**内容。", "\n- 列表项"),
                NO_TOKEN_EMIT_INTERVAL_MS, 4, LARGE_MAX_CHARS, null, sentences::add);

        assertThat(sentences).containsExactly("加粗内容。", "列表项");
        assertThat(result).isEqualTo("加粗内容。 列表项");
    }

    // ==================== 节流推流 ====================

    @Test
    @DisplayName("TC-10 推送间隔不足时只在流结束后推送一次完整文本")
    void tc10_intervalNotReached() {
        List<String> tokens = new ArrayList<>();

        splitter.consumeStream(Flux.just("你好世界", "今天天气", "明天更好"),
                NO_TOKEN_EMIT_INTERVAL_MS, 4, LARGE_MAX_CHARS, tokens::add, null);

        assertThat(tokens).containsExactly("你好世界今天天气明天更好");
    }

    @Test
    @DisplayName("TC-11 字符增量不足时只在流结束后推送一次完整文本")
    void tc11_charsDeltaNotReached() {
        List<String> tokens = new ArrayList<>();

        splitter.consumeStream(Flux.just("你好世界", "今天天气", "明天更好"),
                0, 1_000_000, LARGE_MAX_CHARS, tokens::add, null);

        assertThat(tokens).containsExactly("你好世界今天天气明天更好");
    }

    @Test
    @DisplayName("TC-12 间隔与增量下限保护：配置 10ms / 1 字仍按 80ms / 4 字生效")
    void tc12_lowerBoundProtection() {
        List<String> tokens = new ArrayList<>();

        splitter.consumeStream(Flux.just("你好世界", "今天天气", "明天更好"),
                10, 1, LARGE_MAX_CHARS, tokens::add, null);

        assertThat(tokens).containsExactly("你好世界今天天气明天更好");
    }

    @Test
    @DisplayName("TC-13 间隔与增量都满足时按累计文本多次推流")
    void tc13_tokensEmittedWhenThrottleSatisfied() {
        List<String> tokens = new ArrayList<>();

        String result = splitter.consumeStream(
                Flux.just("你好世界", "今天天气", "明天更好").delayElements(Duration.ofMillis(150)),
                80, 4, LARGE_MAX_CHARS, tokens::add, null);

        assertThat(tokens).containsExactly(
                "你好世界",
                "你好世界今天天气",
                "你好世界今天天气明天更好",
                "你好世界今天天气明天更好");
        assertThat(result).isEqualTo("你好世界今天天气明天更好");
    }

    @Test
    @DisplayName("TC-14 归一化为空白的内容不推流，仅在结尾推送兜底文案")
    void tc14_blankNormalizedNotEmitted() {
        List<String> tokens = new ArrayList<>();

        String result = splitter.consumeStream(
                Flux.just("**", "**").delayElements(Duration.ofMillis(150)),
                80, 4, LARGE_MAX_CHARS, tokens::add, null);

        assertThat(tokens).containsExactly("请继续。");
        assertThat(result).isEqualTo("请继续。");
    }

    // ==================== Markdown 清洗 ====================

    @Test
    @DisplayName("TC-15 去除加粗、代码块与行内代码标记")
    void tc15_stripMarkdownMarkers() {
        assertThat(splitter.normalizeRealtimeText("**加粗**与`行内代码`"))
                .isEqualTo("加粗与行内代码");
        assertThat(splitter.normalizeRealtimeText("```java\nSystem.out.println(1);\n```"))
                .isEqualTo("java System.out.println(1);");
    }

    @Test
    @DisplayName("TC-16 去除行首列表符号（- * +）")
    void tc16_stripListMarkers() {
        assertThat(splitter.normalizeRealtimeText("- 项目一\n* 项目二\n+ 项目三"))
                .isEqualTo("项目一 项目二 项目三");
        assertThat(splitter.normalizeRealtimeText("正文中的 3 - 4 保留"))
                .isEqualTo("正文中的 3 - 4 保留");
    }

    @Test
    @DisplayName("TC-17 折叠连续空白并去除首尾空白")
    void tc17_collapseWhitespace() {
        assertThat(splitter.normalizeRealtimeText("  第一段   第二段\n\t第三段  "))
                .isEqualTo("第一段 第二段 第三段");
    }

    @Test
    @DisplayName("TC-18 null 与空白输入归一化为空串")
    void tc18_nullAndBlank() {
        assertThat(splitter.normalizeRealtimeText(null)).isEmpty();
        assertThat(splitter.normalizeRealtimeText("   \n\t ")).isEmpty();
    }

    // ==================== 超长标点截断 ====================

    @Test
    @DisplayName("TC-19 未超长时返回归一化后的原文")
    void tc19_notTruncated() {
        assertThat(splitter.optimizeForVoice("**你好**，世界", 80)).isEqualTo("你好，世界");
    }

    @Test
    @DisplayName("TC-20 超长且标点位于后半段时截断到该标点")
    void tc20_truncateAtTerminalInSecondHalf() {
        String content = "甲".repeat(40) + "。" + "乙".repeat(60);

        String result = splitter.optimizeForVoice(content, 80);

        assertThat(result).isEqualTo("甲".repeat(40) + "。");
        assertThat(result).hasSize(41);
    }

    @Test
    @DisplayName("TC-21 标点只出现在前半段时截断并追加省略号")
    void tc21_truncateWithEllipsisWhenPunctuationTooEarly() {
        String content = "甲".repeat(10) + "。" + "乙".repeat(100);

        String result = splitter.optimizeForVoice(content, 80);

        assertThat(result).isEqualTo("甲".repeat(10) + "。" + "乙".repeat(69) + "…");
        assertThat(result).hasSize(81).endsWith("…");
    }

    @Test
    @DisplayName("TC-22 完全没有标点时截断并追加省略号")
    void tc22_truncateWithoutPunctuation() {
        String result = splitter.optimizeForVoice("甲".repeat(100), 80);

        assertThat(result).isEqualTo("甲".repeat(80) + "…");
    }

    @Test
    @DisplayName("TC-23 maxChars 小于 80 时按下限 80 生效")
    void tc23_maxCharsLowerBound() {
        String content = "甲".repeat(50) + "。" + "乙".repeat(40);

        assertThat(splitter.optimizeForVoice(content, 10)).isEqualTo("甲".repeat(50) + "。");
    }

    @Test
    @DisplayName("TC-24 空白内容返回兜底文案")
    void tc24_blankContentFallback() {
        assertThat(splitter.optimizeForVoice("   ", 80)).isEqualTo("请继续。");
        assertThat(splitter.optimizeForVoice(null, 80)).isEqualTo("请继续。");
        assertThat(splitter.optimizeForVoice("**```**", 80)).isEqualTo("请继续。");
    }

    @Test
    @DisplayName("TC-25 先归一化再判断长度，Markdown 标记不占预算")
    void tc25_lengthJudgedAfterNormalization() {
        String content = "**" + "甲".repeat(79) + "**";

        assertThat(splitter.optimizeForVoice(content, 80)).isEqualTo("甲".repeat(79));
    }

    // ==================== 终止标点判定 ====================

    @ParameterizedTest
    @ValueSource(strings = {"。", "！", "？", "；", "!", "?", ";", ".", "你好。", "a.b"})
    @DisplayName("TC-26 含终止标点时返回 true")
    void tc26_hasTerminalSinceTrue(String token) {
        assertThat(splitter.hasTerminalSince(token)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "你好", "abc", "…", "，", "、"})
    @DisplayName("TC-27 不含终止标点时返回 false")
    void tc27_hasTerminalSinceFalse(String token) {
        assertThat(splitter.hasTerminalSince(token)).isFalse();
    }

    @Test
    @DisplayName("TC-28 回调内容为累计文本的快照，尾句与返回值保持一致")
    void tc28_callbacksConsistentWithReturnValue() {
        List<String> sentences = new ArrayList<>();
        List<String> tokens = new ArrayList<>();
        Consumer<String> tokenConsumer = tokens::add;

        String result = splitter.consumeStream(Flux.just("第一句。", "第二句。"),
                NO_TOKEN_EMIT_INTERVAL_MS, 4, LARGE_MAX_CHARS, tokenConsumer, sentences::add);

        assertThat(sentences).containsExactly("第一句。", "第二句。");
        assertThat(tokens).containsExactly(result);
        assertThat(result).isEqualTo("第一句。第二句。");
    }
}
