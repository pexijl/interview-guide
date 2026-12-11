package com.manbo.modules.knowledgebase.service;

import com.manbo.infrastructure.ai.gateway.AiChatRequest;
import com.manbo.infrastructure.ai.gateway.AiGatewayService;
import com.manbo.infrastructure.ai.port.AiUserContext;
import com.manbo.infrastructure.ai.runtime.ChatProfile;
import com.manbo.modules.knowledgebase.config.KnowledgeBaseQueryProperties;
import com.manbo.modules.knowledgebase.metrics.RagMetrics;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * RAG Query 改写器：多轮追问消解与单轮短问题扩写。
 *
 * <p>所有降级路径（disabled / blank / skipped / invalid / unchanged / timeout / error）
 * 均在此处打点并回退原问题，保证主检索链路永不中断。</p>
 */
@Slf4j
@Component
public class RagQueryRewriter {

    private static final int MAX_REWRITE_HISTORY_CHAR = 200;
    private static final Pattern FOLLOW_UP_HINT_PATTERN = Pattern.compile(
            "(它|它们|这|这个|这种|这些|那|那个|那种|那些|上面|前面|刚才|上述|后者|前者|两者|区别呢|怎么配|为什么|原理呢|举例|展开|继续|还有吗|对比一下)");
    private static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private final AiGatewayService aiGatewayService;
    private final RagMetrics ragMetrics;
    private final AiUserContext aiUserContext;
    private final PromptTemplate rewritePromptTemplate;
    private final boolean enabled;
    private final boolean conditionalOnly;
    private final long timeoutMs;
    private final int maxOutputChars;
    private final int shortQueryLength;

    public RagQueryRewriter(AiGatewayService aiGatewayService,
                            RagMetrics ragMetrics,
                            AiUserContext aiUserContext,
                            KnowledgeBaseQueryProperties properties,
                            ResourceLoader resourceLoader) throws IOException {
        this.aiGatewayService = aiGatewayService;
        this.ragMetrics = ragMetrics;
        this.aiUserContext = aiUserContext;
        this.rewritePromptTemplate = new PromptTemplate(
                resourceLoader.getResource(properties.getRewritePromptPath())
                        .getContentAsString(StandardCharsets.UTF_8));
        KnowledgeBaseQueryProperties.Rewrite cfg = properties.getRewrite();
        this.enabled = cfg.isEnabled();
        this.conditionalOnly = cfg.isConditionalOnly();
        this.timeoutMs = cfg.getTimeoutMs();
        this.maxOutputChars = cfg.getMaxOutputChars();
        this.shortQueryLength = properties.getSearch().getShortQueryLength();
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 是否需要改写（仅在 conditionalOnly 开启时做条件判断；关闭时一律改写）。
     */
    public boolean shouldRewrite(String question, List<Message> history) {
        if (!conditionalOnly) {
            return true;
        }
        int compactLen = question.replaceAll("\\s+", "").length();
        // 1. 多轮追问：有历史且短问题或含指代词
        if (history != null && !history.isEmpty()) {
            return compactLen <= 12 || FOLLOW_UP_HINT_PATTERN.matcher(question).find();
        }
        // 2. 单轮极短模糊词才触发扩写，正常完整问题跳过改写
        return compactLen <= shortQueryLength;
    }

    /**
     * 执行改写并返回最终用于检索的问题（任何异常/降级均返回原问题）。
     */
    public String rewrite(String question, List<Message> history) {
        if (!enabled) {
            ragMetrics.recordRewriteFallback("disabled");
            return question;
        }
        if (question.isBlank()) {
            ragMetrics.recordRewriteFallback("blank");
            return question;
        }
        if (!shouldRewrite(question, history)) {
            ragMetrics.recordRewriteFallback("skipped");
            return question;
        }
        try {
            Map<String, Object> variables = new HashMap<>();
            variables.put("question", question);
            variables.put("history", formatHistory(history));
            String rewritePrompt = rewritePromptTemplate.render(variables);
            // 提前在当前请求线程捕获 userId，避免异步超时线程丢失 SecurityContext
            Long userId = aiUserContext != null ? aiUserContext.currentUserId() : null;

            AiChatRequest rewriteRequest = AiChatRequest.builder()
                    .userId(userId)
                    .scene("RAG_REWRITE")
                    .chatProfile(ChatProfile.PLAIN)
                    .userPrompt(rewritePrompt)
                    .antiInjectionEnabled(true)
                    .logContext("kb_query_rewrite")
                    .build();

            CompletableFuture<String> future = CompletableFuture.supplyAsync(
                    () -> aiGatewayService.chat(rewriteRequest), EXECUTOR);

            String rewritten = future.get(Math.max(timeoutMs, 500L), TimeUnit.MILLISECONDS);
            if (rewritten == null || rewritten.isBlank()) {
                ragMetrics.recordRewriteFallback("blank");
                return question;
            }
            // 只取首行并做长度护栏，防止模型输出多行解释污染检索
            String normalized = rewritten.lines()
                    .map(String::trim)
                    .filter(line -> !line.isEmpty())
                    .findFirst()
                    .orElse("");
            if (normalized.isBlank() || normalized.length() > maxOutputChars) {
                ragMetrics.recordRewriteFallback("invalid");
                return question;
            }
            if (normalized.equals(question)) {
                ragMetrics.recordRewriteFallback("unchanged");
            }
            log.info("Query rewrite 完成: originLength={}, rewrittenLength={}, changed={}, historySize={}",
                    question.length(), normalized.length(), !normalized.equals(question), history.size());
            return normalized;
        } catch (java.util.concurrent.TimeoutException e) {
            ragMetrics.recordRewriteFallback("timeout");
            log.warn("Query rewrite 超时({}ms)，降级使用原问题继续检索", timeoutMs);
            return question;
        } catch (Exception e) {
            ragMetrics.recordRewriteFallback("error");
            log.warn("Query rewrite 失败，使用原问题继续检索", e);
            return question;
        }
    }

    /**
     * 将历史消息格式化为重写 prompt 中的文本摘要。
     * 每条消息格式：用户: xxx / 助手: xxx
     */
    public String formatHistory(List<Message> history) {
        if (history == null || history.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Message msg : history) {
            if (msg instanceof UserMessage) {
                sb.append("用户: ").append(msg.getText()).append("\n");
            } else if (msg instanceof AssistantMessage) {
                // 截断过长的助手回复，避免 rewrite prompt 过长
                String text = msg.getText();
                if (text.length() > MAX_REWRITE_HISTORY_CHAR) {
                    text = text.substring(0, MAX_REWRITE_HISTORY_CHAR) + "...";
                }
                sb.append("助手: ").append(text).append("\n");
            }
        }
        return sb.toString().trim();
    }
}
