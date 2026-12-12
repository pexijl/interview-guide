package com.manbo.modules.aiprovider.service;

import com.manbo.infrastructure.ai.model.AiVendorType;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;

/**
 * AI 供应商编码生成器。
 *
 * <p>格式：{@code <vendorSlug>-<8位小写字母数字>}（例如 {@code deepseek-k7m2p9x4}）。
 * <ul>
 *   <li>总长度不超过 18 字符，同时满足 {@code ai_provider_configs.provider_code (VARCHAR(64))}
 *       及历史会话表 {@code ai_provider (VARCHAR(50))} 长度约束；</li>
 *   <li>带随机短后缀，避免删除重建后复用旧码导致历史会话误路由，且永不命中保留字 {@code "default"}。</li>
 * </ul>
 */
@Component
public class ProviderCodeGenerator {

    private static final char[] ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyz".toCharArray();
    private static final int SUFFIX_LENGTH = 8;

    private final SecureRandom random = new SecureRandom();

    public String generate(AiVendorType vendorType) {
        String prefix = resolveVendorSlug(vendorType);
        StringBuilder sb = new StringBuilder(prefix.length() + 1 + SUFFIX_LENGTH);
        sb.append(prefix).append('-');
        for (int i = 0; i < SUFFIX_LENGTH; i++) {
            sb.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        }
        return sb.toString();
    }

    private String resolveVendorSlug(AiVendorType vendorType) {
        if (vendorType == null) {
            return "custom";
        }
        return switch (vendorType) {
            case OPENAI -> "openai";
            case ANTHROPIC -> "anthropic";
            case ALIYUN_BAILIAN -> "aliyun";
            case DEEPSEEK -> "deepseek";
            case OLLAMA -> "ollama";
            case CUSTOM -> "custom";
        };
    }
}
