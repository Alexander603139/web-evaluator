package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.core.scenario.ScenarioContext;
import com.webevaluator.core.scenario.ScenarioEngine;
import com.webevaluator.core.scenario.ScenarioResult;
import com.webevaluator.core.scenario.ScenarioStep;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class BddScenarioEngine implements ScenarioEngine {

    private final BddParser parser;
    private final ObjectMapper objectMapper;

    @Override
    public ScenarioResult execute(ScenarioContext context) {
        BddScenarioConfig config = parseConfig(context.getScenarioConfig());
        BddParser.ParsedScenario scenario = parser.parse(config.getStepsText());

        List<ScenarioStep> steps = new ArrayList<>();
        int n = 1;
        for (BddParser.ParsedStep ps : scenario.steps()) {
            BddScenarioStep.BddScenarioStepBuilder b = BddScenarioStep.builder()
                    .stepNumber(n++)
                    .gherkinLine(ps.line())
                    .action(ps.action())
                    .args(ps.args())
                    .timestamp(OffsetDateTime.now());
            if (ps.recognized()) {
                b.status("success");
                b.errors(List.of());
                if (ps.args() != null) {
                    b.expected(ps.args().get("expected"));
                }
            } else {
                b.status("failed");
                b.errors(List.of(ps.reason() != null ? ps.reason() : "Шаг не распознан"));
            }
            steps.add(b.build());
        }

        int errorCount = (int) steps.stream().filter(s -> "failed".equals(s.getStatus())).count();

        return ScenarioResult.builder()
                .totalSteps(steps.size())
                .errorCount(errorCount)
                .goalAchieved(errorCount == 0)
                .seed(null)
                .steps(steps)
                .build();
    }

    private BddScenarioConfig parseConfig(String raw) {
        if (raw == null || raw.isBlank()) return new BddScenarioConfig();
        String trimmed = raw.trim();
        if (trimmed.startsWith("{")) {
            try {
                return objectMapper.readValue(trimmed, BddScenarioConfig.class);
            } catch (Exception e) {
                log.warn("Failed to parse BDD scenarioConfig as JSON: {}", e.getMessage());
            }
        }
        // Plain text — treat whole string as stepsText
        BddScenarioConfig c = new BddScenarioConfig();
        c.setStepsText(trimmed);
        return c;
    }
}