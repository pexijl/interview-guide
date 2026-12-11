package com.manbo.modules.knowledgebase.service;

import com.manbo.infrastructure.constant.PromptSecurityConstants;
import com.manbo.modules.knowledgebase.config.KnowledgeBaseQueryProperties;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * RAG 提示词构建器：负责系统/用户提示词模板的加载与渲染，
 * 与查询改写、检索编排解耦，便于独立单测与基线复现。
 */
@Component
public class RagPromptBuilder {

    private final PromptTemplate systemPromptTemplate;
    private final PromptTemplate userPromptTemplate;

    public RagPromptBuilder(KnowledgeBaseQueryProperties properties, ResourceLoader resourceLoader) throws IOException {
        this.systemPromptTemplate = new PromptTemplate(
                resourceLoader.getResource(properties.getSystemPromptPath())
                        .getContentAsString(StandardCharsets.UTF_8));
        this.userPromptTemplate = new PromptTemplate(
                resourceLoader.getResource(properties.getUserPromptPath())
                        .getContentAsString(StandardCharsets.UTF_8));
    }

    public String buildSystemPrompt() {
        return systemPromptTemplate.render() + PromptSecurityConstants.ANTI_INJECTION_INSTRUCTION;
    }

    public String buildUserPrompt(String context, String question) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("context", context);
        variables.put("question", question);
        return userPromptTemplate.render(variables);
    }
}
