package com.webevaluator.ai.gateway.model;

import java.util.List;
import java.util.Map;

public record EffectiveConfig(
        Weights weights,
        List<String> blacklistSelectors,
        Map<String, List<String>> fuzzValues,
        String reasoning
) {
    public record Weights(
            Integer clickWeight,
            Integer typeWeight,
            Integer scrollWeight,
            Integer keyboardWeight,
            Integer doubleClickWeight,
            Integer navigationWeight
    ) {}
}