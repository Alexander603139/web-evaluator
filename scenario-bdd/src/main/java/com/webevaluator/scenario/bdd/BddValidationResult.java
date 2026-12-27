package com.webevaluator.scenario.bdd;

import java.util.List;

public record BddValidationResult(
        boolean valid,
        String format,
        List<StepCheck> steps,
        List<String> errors
) {
    public record StepCheck(String line, boolean recognized, String reason) {}
}
