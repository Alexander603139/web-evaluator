package com.webevaluator.scenario.bdd;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class BddValidationService {

    private final BddParser parser;

    public BddValidationResult validate(String stepsText) {
        BddParser.ParsedScenario scenario = parser.parse(stepsText);

        List<BddValidationResult.StepCheck> steps = scenario.steps().stream()
                .map(ps -> new BddValidationResult.StepCheck(
                        ps.line(),
                        ps.recognized(),
                        ps.recognized() ? null : ps.reason()))
                .toList();

        List<String> errors = steps.isEmpty() ? List.of("Нет ни одного шага") : List.of();
        boolean valid = errors.isEmpty() && steps.stream().allMatch(BddValidationResult.StepCheck::recognized);

        return new BddValidationResult(valid, scenario.format().name(), steps, errors);
    }
}
