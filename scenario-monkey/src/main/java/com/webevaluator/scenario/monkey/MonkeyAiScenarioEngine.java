package com.webevaluator.scenario.monkey;

import com.webevaluator.core.scenario.ScenarioContext;
import com.webevaluator.core.scenario.ScenarioEngine;
import com.webevaluator.core.scenario.ScenarioResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component("monkey_aiScenarioEngine")
@RequiredArgsConstructor
public class MonkeyAiScenarioEngine implements ScenarioEngine {

    private final MonkeyScenarioEngine baseEngine;

    @Override
    public ScenarioResult execute(ScenarioContext context) {
        // Этап 1: каркас. AI-пайплайн (Pre/During/Post) будет добавлен на этапах 4–6.
        return baseEngine.execute(context);
    }
}