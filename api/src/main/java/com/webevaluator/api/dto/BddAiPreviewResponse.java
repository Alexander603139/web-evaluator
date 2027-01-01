package com.webevaluator.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
@AllArgsConstructor
public class BddAiPreviewResponse {
    private boolean valid;
    private List<String> errors;
    private List<Step> steps;

    @Data
    @Builder
    @AllArgsConstructor
    public static class Step {
        private String gherkinLine;
        private String scenarioName;
        private int scenarioIndex;
        private String featureName;
        private String mappingStatus;   // FOUND | NEEDS_AI
        private String action;
        private String plannedLocator;
    }
}
