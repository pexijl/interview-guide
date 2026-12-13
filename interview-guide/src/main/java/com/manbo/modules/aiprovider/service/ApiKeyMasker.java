package com.manbo.modules.aiprovider.service;

/**
 * API Key 脱敏工具：仅在密钥写入时生成脱敏副本落库，查询侧零解密。
 */
final class ApiKeyMasker {

    private ApiKeyMasker() {
    }

    /**
     * 生成长度不超过 32 的脱敏字符串；空密钥返回 {@code null} 以区分「未配置」与「已配置」。
     */
    static String mask(String plainApiKey) {
        if (plainApiKey == null || plainApiKey.isBlank()) {
            return null;
        }
        String trimmed = plainApiKey.trim();
        int len = trimmed.length();
        if (len <= 6) {
            return "***";
        }
        if (len <= 10) {
            return trimmed.substring(0, 2) + "****" + trimmed.substring(len - 2);
        }
        return trimmed.substring(0, 4) + "****" + trimmed.substring(len - 4);
    }
}
