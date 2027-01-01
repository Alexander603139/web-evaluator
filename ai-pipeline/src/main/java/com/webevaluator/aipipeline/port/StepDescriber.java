package com.webevaluator.aipipeline.port;

import com.webevaluator.core.scenario.ScenarioStep;

public interface StepDescriber {

    String action(ScenarioStep step);

    String target(ScenarioStep step);

    /** true — сценарий BDD-AI (использует BDD-специфичные промпты в PostRunService). */
    default boolean isBdd() { return false; }
}
