package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class BddScenarioConfig {
    private String stepsText;
    private int elementTimeoutMs = 3000;
    private int navigationTimeoutMs = 30000;
    private boolean stopOnFailure = false;
    private boolean screenshotOnFailure = true;
}