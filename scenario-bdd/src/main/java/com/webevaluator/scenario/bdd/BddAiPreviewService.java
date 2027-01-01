package com.webevaluator.scenario.bdd;

import com.webevaluator.scenario.bdd.ast.ExamplesAst;
import com.webevaluator.scenario.bdd.ast.FeatureAst;
import com.webevaluator.scenario.bdd.ast.ScenarioAst;
import com.webevaluator.scenario.bdd.ast.StepAst;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class BddAiPreviewService {

    private final BddParser parser;

    public record StepPreview(
            String gherkinLine,
            String scenarioName,
            int scenarioIndex,
            String featureName,
            String mappingStatus,   // FOUND | NEEDS_AI | SYNTAX_ERROR
            String action,
            String plannedLocator
    ) {}

    public record PreviewResult(
            boolean valid,
            List<String> errors,
            List<StepPreview> steps
    ) {}

    public PreviewResult preview(String gherkinText) {
        if (gherkinText == null || gherkinText.isBlank()) {
            return new PreviewResult(false, List.of("Пустой gherkinText"), List.of());
        }

        FeatureAst ast = parser.parseFeature(gherkinText);
        List<String> errors = new ArrayList<>(ast.errors());

        List<StepPreview> previewSteps = new ArrayList<>();
        int scenarioIndex = 0;
        for (ScenarioAst sc : ast.scenarios()) {
            if (sc.outline() && !sc.examples().isEmpty()) {
                for (ExamplesAst ex : sc.examples()) {
                    for (Map<String, String> row : ex.rows()) {
                        List<StepAst> expanded = new ArrayList<>(ast.background());
                        for (StepAst s : sc.steps()) expanded.add(substitute(s, row));
                        addPreviewSteps(previewSteps, sc.name(), scenarioIndex++, ast.name(), expanded);
                    }
                }
            } else {
                List<StepAst> all = new ArrayList<>(ast.background());
                all.addAll(sc.steps());
                addPreviewSteps(previewSteps, sc.name(), scenarioIndex++, ast.name(), all);
            }
        }

        boolean valid = errors.isEmpty();
        return new PreviewResult(valid, errors, previewSteps);
    }

    private void addPreviewSteps(List<StepPreview> out, String scenarioName, int scenarioIndex,
                                 String featureName, List<StepAst> steps) {
        for (StepAst step : steps) {
            String gherkinLine = step.keyword() + " " + step.text();
            BddParser.ParsedScenario parsed = parser.parse(step.text());
            if (parsed.steps().size() == 1 && parsed.steps().get(0).recognized()) {
                BddParser.ParsedStep ps = parsed.steps().get(0);
                String locator = extractLocator(ps.args());
                out.add(new StepPreview(gherkinLine, scenarioName, scenarioIndex, featureName,
                        "FOUND", ps.action(), locator));
            } else {
                out.add(new StepPreview(gherkinLine, scenarioName, scenarioIndex, featureName,
                        "NEEDS_AI", null, "будет сгенерирован"));
            }
        }
    }

    private String extractLocator(Map<String, String> args) {
        if (args == null) return null;
        String sel = args.get("selector");
        if (sel != null && !sel.isBlank()) return sel;
        String target = args.get("target");
        if (target != null && !target.isBlank()) return target;
        return null;
    }

    private StepAst substitute(StepAst step, Map<String, String> row) {
        String text = step.text();
        for (Map.Entry<String, String> e : row.entrySet()) {
            text = text.replace("<" + e.getKey() + ">", e.getValue());
        }
        return new StepAst(step.keyword(), step.rawKeyword(), text, step.lineNumber());
    }
}
