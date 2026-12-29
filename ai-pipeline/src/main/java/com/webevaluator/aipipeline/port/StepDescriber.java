package com.webevaluator.aipipeline.port;

import com.webevaluator.core.scenario.ScenarioStep;

public interface StepDescriber {

    String action(ScenarioStep step);

    String target(ScenarioStep step);
}
