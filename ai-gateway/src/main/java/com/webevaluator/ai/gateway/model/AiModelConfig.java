package com.webevaluator.ai.gateway.model;

public record AiModelConfig(
        String slug,
        String baseUrl,
        String modelName,
        int dimension,
        boolean requiresPrefix,
        String apiKey
) {
}
