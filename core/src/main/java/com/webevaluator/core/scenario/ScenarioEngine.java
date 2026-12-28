package com.webevaluator.core.scenario;

public interface ScenarioEngine {
    ScenarioResult execute(ScenarioContext context);

    default boolean supportsSeed() {
        return false;
    }
}
