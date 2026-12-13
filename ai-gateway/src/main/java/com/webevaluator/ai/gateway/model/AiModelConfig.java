package com.webevaluator.ai.gateway.model;

public record AiModelConfig(
        String slug,
        String baseUrl,
        String modelName,
        Integer dimension,
        boolean requiresPrefix,
        String apiKey
) {
}
