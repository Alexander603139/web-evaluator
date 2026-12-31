package com.webevaluator.scenario.bdd;

import com.webevaluator.aipipeline.service.AiScenarioPipeline;
import com.webevaluator.core.scenario.ScenarioContext;
import com.webevaluator.core.scenario.ScenarioEngine;
import com.webevaluator.core.scenario.ScenarioResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component("bdd_aiScenarioEngine")
@RequiredArgsConstructor
public class BddAiScenarioEngine implements ScenarioEngine {

    private final AiScenarioPipeline pipeline;
    private final BddAiBackend backend;

    @Override
    public boolean supportsSeed() { return true; }

    @Override
    public ScenarioResult execute(ScenarioContext context) {
        return pipeline.execute(context, backend);
    }
}