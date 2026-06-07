package com.wuxx.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class QwenApiKeyGuard {

    private final String apiKey;

    public QwenApiKeyGuard(@Value("${spring.ai.openai.api-key}") String apiKey) {
        this.apiKey = apiKey;
    }

    public void ensureConfigured() {
        if (apiKey.isBlank() || "not-configured".equals(apiKey)) {
            throw new IllegalStateException(
                    "未配置 DASHSCOPE_API_KEY，请在启动 Spring Boot 前设置该环境变量"
            );
        }
    }
}
