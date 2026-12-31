package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class BddScenarioConfig {
    private Long seed = null;
    private String stepsText;
    private int elementTimeoutMs = 3000;
    private int navigationTimeoutMs = 30000;
    private boolean stopOnFailure = false;
    private int maxDurationSeconds = 300;
    private int throttleMs = 0;

    // BDD-AI pre-run
    private String gherkinText;
    private String featureName;
    private List<ResolvedStep> resolvedSteps;

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ResolvedStep {
        private String action;
        private Map<String, String> args;
        private String gherkinLine;
        private String scenarioName;
        private Integer scenarioIndex;
        private String featureName;
    }
}