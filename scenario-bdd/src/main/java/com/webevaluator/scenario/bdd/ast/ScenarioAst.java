package com.webevaluator.scenario.bdd.ast;

import java.util.List;

public record ScenarioAst(
        String name,
        boolean outline,
        List<StepAst> steps,
        List<ExamplesAst> examples
) {}