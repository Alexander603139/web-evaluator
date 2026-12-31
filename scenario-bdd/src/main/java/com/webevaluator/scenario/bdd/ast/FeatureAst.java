package com.webevaluator.scenario.bdd.ast;

import java.util.List;

public record FeatureAst(
        String name,
        List<StepAst> background,
        List<ScenarioAst> scenarios,
        List<String> errors
) {}