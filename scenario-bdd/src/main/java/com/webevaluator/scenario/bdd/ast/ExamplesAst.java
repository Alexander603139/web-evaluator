package com.webevaluator.scenario.bdd.ast;

import java.util.List;
import java.util.Map;

public record ExamplesAst(
        List<String> headers,
        List<Map<String, String>> rows
) {}