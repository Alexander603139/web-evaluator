package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.annotation.JsonTypeName;
import com.webevaluator.core.scenario.ScenarioStep;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

import java.util.Map;

@Getter
@SuperBuilder(toBuilder = true)
@NoArgsConstructor
@EqualsAndHashCode(callSuper = true)
@JsonTypeName("BDD")
public class BddScenarioStep extends ScenarioStep {
    private String gherkinLine;
    private String action;
    private Map<String, String> args;
    private String expected;
    private String actual;

    // BDD-AI: иерархия для живой документации
    private String featureName;
    private String scenarioName;
    private Integer scenarioIndex;
}
