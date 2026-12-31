package com.webevaluator.scenario.bdd.ast;

public record StepAst(
        String keyword,
        String rawKeyword,
        String text,
        int lineNumber
) {}