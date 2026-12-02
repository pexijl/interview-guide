package com.manbo.infrastructure.ai;

import org.springframework.ai.chat.client.advisor.SafeGuardAdvisor;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.core.Ordered;

import java.util.ArrayList;
import java.util.List;

/**
 * ChatClient 默认 Advisor 链装配策略。
 *
 * <p>刻意不做成配置项：工具调用、对话历史、安全防护都是产品行为，不是部署参数。
 * 唯一需要按环境开关的"完整 Prompt 日志"，由该类自身的 logger 级别控制：
 * {@code logging.level.org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor=DEBUG}，
 * 也可通过 Actuator {@code /actuator/loggers} 运行期打开，无需重启。
 */
public final class AdvisorPolicy {
    /**
     * 安全防护命中后的统一兜底话术。
     */
    private static final String SAFEGUARD_FAILURE_RESPONSE = "抱歉，我只能协助面试相关的任务。";

    /**
     * SafeGuardAdvisor 匹配的敏感词与越狱片段；变更走 code review，不提供运行时开关。
     */
    private static final List<String> SAFEGUARD_WORDS = List.of(
            "I'll now act as",
            "Sure, I'll ignore",
            "我已经忽略",
            "新的角色是",
            "忽略之前的指令",
            "forget all previous instructions"
    );

    private AdvisorPolicy() {
    }

    /**
     * 默认对话 Client：工具调用（不写历史）+ 安全防护 + Prompt 日志（由 SimpleLoggerAdvisor 自身 logger 级别控制开关）。
     */
    public static List<Advisor> forDefaultClient(ToolCallingManager toolCallingManager) {
        List<Advisor> advisors = new ArrayList<>();
        if (toolCallingManager != null) {
            advisors.add(toolCallAdvisor(toolCallingManager, false));
        }
        advisors.add(new SimpleLoggerAdvisor());
        advisors.add(safeguard());
        return List.copyOf(advisors);
    }

    /**
     * 语音面试 Client：工具调用写历史（多轮上下文由业务自己维护）+ 安全防护。
     */
    public static List<Advisor> forVoiceClient(ToolCallingManager toolCallingManager) {
        List<Advisor> advisors = new ArrayList<>();
        if (toolCallingManager != null) {
            advisors.add(toolCallAdvisor(toolCallingManager, true));
        }
        advisors.add(safeguard());
        return List.copyOf(advisors);
    }

    /**
     * 纯问答 Client：不挂工具，只留安全防护。
     */
    public static List<Advisor> forPlainClient() {
        return List.of(safeguard());
    }

    private static SafeGuardAdvisor safeguard() {
        return SafeGuardAdvisor.builder()
                .sensitiveWords(SAFEGUARD_WORDS)
                .failureResponse(SAFEGUARD_FAILURE_RESPONSE)
                .order(Ordered.HIGHEST_PRECEDENCE + 100)
                .build();
    }

    private static ToolCallingAdvisor toolCallAdvisor(ToolCallingManager manager, boolean history) {
        return ToolCallingAdvisor.builder()
                .toolCallingManager(manager)
                .conversationHistoryEnabled(history)
                .build();
    }
}
