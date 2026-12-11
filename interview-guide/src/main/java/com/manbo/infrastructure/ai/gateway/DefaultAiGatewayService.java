package com.manbo.infrastructure.ai.gateway;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.StructuredOutputInvoker;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.port.AiUserContext;
import com.manbo.infrastructure.ai.runtime.*;
import com.manbo.infrastructure.constant.PromptSecurityConstants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.Logger;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;

/**
 * {@link AiGatewayService} 默认实现：
 * 串起 {@code AiConfigResolver -> AiClientFactory -> 统一异常归一化 & Micrometer 指标}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DefaultAiGatewayService implements AiGatewayService {

    private final AiConfigResolver configResolver;
    private final AiClientFactory clientFactory;
    private final AiUserContext userContext;
    private final StructuredOutputInvoker structuredOutputInvoker;
    private final AiExceptionTranslator exceptionTranslator;
    private final AiGatewayMetrics metrics;

    @Override
    public String chat(AiChatRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        long startNanos = System.nanoTime();
        String protocol = "unknown";
        try {
            ResolvedAiConfig resolved = resolveChatConfig(request);
            protocol = resolved.effectiveProtocol();
            ChatClient chatClient = clientFactory.getChatClient(resolved, request.chatProfile());

            ChatResponse response = buildPromptSpec(chatClient, request)
                    .call()
                    .chatResponse();

            String content = extractText(response);
            if (response != null) {
                metrics.recordUsage(protocol, request.scene(), response.getMetadata().getUsage());
            }
            metrics.recordSuccess("chat", protocol, request.scene(), startNanos);
            return content;
        } catch (Throwable t) {
            BusinessException normalized = exceptionTranslator.translate(t);
            metrics.recordFailure("chat", protocol, request.scene(), normalized.getCode(), startNanos);
            throw normalized;
        }
    }

    @Override
    public Flux<String> stream(AiChatRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        long startNanos = System.nanoTime();
        ResolvedAiConfig resolved;
        ChatClient chatClient;
        try {
            resolved = resolveChatConfig(request);
            chatClient = clientFactory.getChatClient(resolved, request.chatProfile());
        } catch (Throwable t) {
            BusinessException normalized = exceptionTranslator.translate(t);
            metrics.recordFailure("stream", "unknown", request.scene(), normalized.getCode(), startNanos);
            return Flux.error(normalized);
        }

        String protocol = resolved.effectiveProtocol();
        AtomicBoolean firstTokenSeen = new AtomicBoolean(false);
        AtomicBoolean terminalRecorded = new AtomicBoolean(false);
        AtomicReference<Usage> lastUsage = new AtomicReference<>();

        return buildPromptSpec(chatClient, request)
                .stream()
                .chatResponse()
                .doOnNext(chatResponse -> {
                    Usage usage = chatResponse.getMetadata().getUsage();
                    if (usage.getPromptTokens() > 0 || usage.getCompletionTokens() > 0) {
                        lastUsage.set(usage);
                    }
                })
                .map(this::extractText)
                .filter(StringUtils::hasLength)
                .doOnNext(token -> {
                    if (firstTokenSeen.compareAndSet(false, true)) {
                        metrics.recordTtft(protocol, request.scene(), startNanos);
                    }
                })
                .onErrorMap(exceptionTranslator::translate)
                .doOnComplete(() -> {
                    if (terminalRecorded.compareAndSet(false, true)) {
                        metrics.recordUsage(protocol, request.scene(), lastUsage.get());
                        metrics.recordSuccess("stream", protocol, request.scene(), startNanos);
                    }
                })
                .doOnCancel(() -> {
                    if (terminalRecorded.compareAndSet(false, true)) {
                        metrics.recordUsage(protocol, request.scene(), lastUsage.get());
                        metrics.recordSuccess("stream", protocol, request.scene(), startNanos);
                    }
                })
                .doOnError(err -> {
                    if (terminalRecorded.compareAndSet(false, true)) {
                        int code = err instanceof BusinessException be
                                ? be.getCode()
                                : ErrorCode.AI_SERVICE_ERROR.getCode();
                        metrics.recordFailure("stream", protocol, request.scene(), code, startNanos);
                    }
                });
    }

    @Override
    public <T> T structured(AiChatRequest request, Class<T> responseType) {
        Objects.requireNonNull(responseType, "responseType must not be null");
        BeanOutputConverter<T> converter = new BeanOutputConverter<>(responseType);
        String systemPrompt = request.systemPrompt();
        String format = converter.getFormat();
        String systemWithFormat = StringUtils.hasText(systemPrompt)
                ? systemPrompt + "\n\n" + format
                : format;
        AiChatRequest enriched = AiChatRequest.builder()
                .userId(request.userId())
                .scene(request.scene())
                .modelId(request.modelId())
                .providerCode(request.providerCode())
                .chatProfile(request.chatProfile())
                .systemPrompt(systemWithFormat)
                .historyMessages(request.historyMessages())
                .userPrompt(request.userPrompt())
                .antiInjectionEnabled(request.isAntiInjectionEnabled())
                .logContext(request.logContext())
                .build();
        return structured(enriched, converter, ErrorCode.AI_SERVICE_ERROR, "结构化输出失败：", log);
    }

    @Override
    public <T> T structured(
            AiChatRequest request,
            BeanOutputConverter<T> outputConverter,
            ErrorCode errorCode,
            String errorPrefix,
            Logger callerLog
    ) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(outputConverter, "outputConverter must not be null");
        long startNanos = System.nanoTime();
        String protocol = "unknown";
        try {
            ResolvedAiConfig resolved = resolveChatConfig(request);
            protocol = resolved.effectiveProtocol();
            ChatClient chatClient = clientFactory.getChatClient(resolved, request.chatProfile());

            // StructuredOutputInvoker 内部会追加 ANTI_INJECTION_INSTRUCTION，此处直接透传原始 systemPrompt
            String systemPrompt = request.systemPrompt() == null ? "" : request.systemPrompt();
            final String finalProtocol = protocol;
            LongAdder promptTokens = new LongAdder();
            LongAdder completionTokens = new LongAdder();
            T result = structuredOutputInvoker.invoke(
                    chatClient,
                    systemPrompt,
                    request.userPrompt(),
                    outputConverter,
                    errorCode != null ? errorCode : ErrorCode.AI_SERVICE_ERROR,
                    errorPrefix != null ? errorPrefix : "结构化输出失败：",
                    request.logContext(),
                    callerLog != null ? callerLog : log,
                    usage -> {
                        metrics.recordUsage(finalProtocol, request.scene(), usage);
                        int pt = usage.getPromptTokens();
                        if (pt > 0) {
                            promptTokens.add(pt);
                        }
                        int ct = usage.getCompletionTokens();
                        if (ct > 0) {
                            completionTokens.add(ct);
                        }
                    }
            );
            metrics.recordSuccess("structured", protocol, request.scene(), startNanos);
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
            log.info("AI structured完成: scene={}, protocol={}, model={}, profile={}, promptTokens={}, completionTokens={}, elapsedMs={}",
                    request.scene(), finalProtocol, resolved.modelName(), request.chatProfile(),
                    promptTokens.sum(), completionTokens.sum(), elapsedMs);
            return result;
        } catch (Throwable t) {
            BusinessException normalized = exceptionTranslator.translate(t);
            metrics.recordFailure("structured", protocol, request.scene(), normalized.getCode(), startNanos);
            throw normalized;
        }
    }

    @Override
    public ChatClient resolveChatClient(AiRouteRequest route, ChatProfile profile) {
        Objects.requireNonNull(route, "route must not be null");
        ResolvedAiConfig resolved = configResolver.resolve(route);
        return clientFactory.getChatClient(resolved, profile != null ? profile : ChatProfile.DEFAULT);
    }

    private ResolvedAiConfig resolveChatConfig(AiChatRequest request) {
        Long effectiveUserId = request.userId() != null ? request.userId() : userContext.currentUserId();
        AiRouteRequest route = AiRouteRequest.builder()
                .userId(effectiveUserId)
                .modelType(AiModelType.CHAT)
                .scene(request.scene())
                .modelId(request.modelId())
                .providerCode(request.providerCode())
                .build();
        return configResolver.resolve(route);
    }

    private ChatClient.ChatClientRequestSpec buildPromptSpec(ChatClient chatClient, AiChatRequest request) {
        ChatClient.ChatClientRequestSpec spec = chatClient.prompt();
        String securedSystem = buildSystemPrompt(request);
        if (StringUtils.hasText(securedSystem)) {
            spec = spec.system(securedSystem);
        }
        if (!request.historyMessages().isEmpty()) {
            spec = spec.messages(request.historyMessages());
        }
        if (StringUtils.hasText(request.userPrompt())) {
            spec = spec.user(request.userPrompt());
        }
        return spec;
    }

    private String buildSystemPrompt(AiChatRequest request) {
        String raw = request.systemPrompt();
        if (!request.isAntiInjectionEnabled()) {
            return raw;
        }
        if (!StringUtils.hasText(raw)) {
            return PromptSecurityConstants.ANTI_INJECTION_INSTRUCTION;
        }
        if (raw.contains("# 安全边界")) {
            return raw;
        }
        return raw + "\n\n" + PromptSecurityConstants.ANTI_INJECTION_INSTRUCTION;
    }

    private String extractText(ChatResponse response) {
        if (response == null) {
            return "";
        }
        Generation result = response.getResult();
        if (result == null) {
            return "";
        }
        String text = result.getOutput().getText();
        return text != null ? text : "";
    }
}
