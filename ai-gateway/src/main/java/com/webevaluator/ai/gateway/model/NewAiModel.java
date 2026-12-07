package com.webevaluator.ai.gateway.model;

public record NewAiModel(
        String slug,
        String name,
        String baseUrl,
        String modelName,
        int dimension,
        boolean requiresPrefix,
        String apiKey
) {
}
