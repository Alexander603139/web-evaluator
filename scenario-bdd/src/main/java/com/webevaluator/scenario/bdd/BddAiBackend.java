package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.ai.gateway.model.EffectiveConfig;
import com.webevaluator.ai.gateway.service.ChatService;
import com.webevaluator.aipipeline.port.AiScenarioBackend;
import com.webevaluator.aipipeline.port.StepDescriber;
import com.webevaluator.aipipeline.service.PostRunService;
import com.webevaluator.core.scenario.ScenarioContext;
import com.webevaluator.core.scenario.ScenarioResult;
import com.webevaluator.core.scenario.ScenarioStep;
import com.webevaluator.scenario.bdd.ast.ExamplesAst;
import com.webevaluator.scenario.bdd.ast.FeatureAst;
import com.webevaluator.scenario.bdd.ast.ScenarioAst;
import com.webevaluator.scenario.bdd.ast.StepAst;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class BddAiBackend implements AiScenarioBackend {

    private static final StepDescriber DESCRIBER = new StepDescriber() {
        @Override public String action(ScenarioStep step) {
            return step instanceof BddScenarioStep bs ? bs.getAction() : null;
        }
        @Override public String target(ScenarioStep step) {
            return step instanceof BddScenarioStep bs ? bs.getGherkinLine() : null;
        }
    };

    private final BddScenarioEngine baseEngine;
    private final BddParser parser;
    private final ChatService chatService;
    private final ObjectMapper objectMapper;

    @Override
    public StepDescriber stepDescriber() { return DESCRIBER; }

    @Override
    public BaseRun runBase(ScenarioContext context, JsonNode aiOpts, AiModelConfig duringRunVlm, boolean withHook) {
        preProcessGherkin(context);

        if (!withHook) {
            return new BaseRun(baseEngine.execute(context), null);
        }
        int auditInterval = aiOpts.path("vlmAuditStepInterval").asInt(15);
        int maxAudits = aiOpts.path("vlmMaxAudits").asInt(6);
        BddAiDuringRunHook hook = new BddAiDuringRunHook(duringRunVlm, auditInterval, maxAudits,
                chatService, context.getArtifactUploader(), context.getJobId(), objectMapper);
        ScenarioResult result = baseEngine.executeWithHook(context, hook);
        return new BaseRun(result, hook.getFinalScreenshotBytes());
    }

    @Override
    public String mergeConfig(JsonNode origCfg, JsonNode aiOpts, EffectiveConfig ec) {
        // BDD pre-run не использует SmartConfigService (monkey-версия) — no-op.
        return origCfg.toString();
    }

    @Override
    public List<ScenarioStep> applyFailureReasons(List<ScenarioStep> steps,
                                                  List<PostRunService.StepFailureReason> reasons) {
        List<ScenarioStep> out = new ArrayList<>(steps);
        for (PostRunService.StepFailureReason r : reasons) {
            ScenarioStep step = out.get(r.index());
            if (!(step instanceof BddScenarioStep bs)) continue;
            List<String> newErrors = new ArrayList<>(bs.getErrors() != null ? bs.getErrors() : List.of());
            newErrors.add("[VLM] " + r.reason());
            out.set(r.index(), bs.toBuilder().errors(newErrors).build());
        }
        return out;
    }

    /**
     * Разворачивает Gherkin (Background, Scenario Outline + Examples) и для каждого шага
     * пытается найти готовое определение через legacy BddParser. Результат — в effectiveConfig.
     * AI-генерация JSON-плана (enableAiStepGeneration) — в 1.4b.
     */
    private void preProcessGherkin(ScenarioContext context) {
        try {
            JsonNode origCfg = objectMapper.readTree(
                    context.getScenarioConfig() == null ? "{}" : context.getScenarioConfig());
            String gherkin = origCfg.path("gherkinText").asText(null);
            if (gherkin == null || gherkin.isBlank()) {
                gherkin = origCfg.path("stepsText").asText(null);
            }
            if (gherkin == null || gherkin.isBlank()) {
                return;
            }

            FeatureAst ast = parser.parseFeature(gherkin);
            if (!ast.errors().isEmpty()) {
                log.warn("BDD AI pre-run: Gherkin parse errors: {}", ast.errors());
            }
            if (ast.scenarios().isEmpty()) {
                return;
            }

            List<ObjectNode> resolved = new ArrayList<>();
            int scenarioIndex = 0;
            for (ScenarioAst sc : ast.scenarios()) {
                if (sc.outline() && !sc.examples().isEmpty()) {
                    for (ExamplesAst ex : sc.examples()) {
                        for (Map<String, String> row : ex.rows()) {
                            List<StepAst> expanded = new ArrayList<>(ast.background());
                            for (StepAst s : sc.steps()) expanded.add(substitute(s, row));
                            addScenarioSteps(resolved, sc.name(), scenarioIndex++, ast.name(), expanded);
                        }
                    }
                } else {
                    List<StepAst> all = new ArrayList<>(ast.background());
                    all.addAll(sc.steps());
                    addScenarioSteps(resolved, sc.name(), scenarioIndex++, ast.name(), all);
                }
            }

            ObjectNode root = origCfg.deepCopy();
            root.put("featureName", ast.name());
            ArrayNode arr = objectMapper.createArrayNode();
            resolved.forEach(arr::add);
            root.set("resolvedSteps", arr);
            context.setEffectiveConfig(objectMapper.writeValueAsString(root));
        } catch (Exception e) {
            log.warn("BDD AI pre-run failed: {}", e.getMessage());
        }
    }

    private void addScenarioSteps(List<ObjectNode> resolved, String scenarioName, int scenarioIndex,
                                  String featureName, List<StepAst> steps) {
        for (StepAst step : steps) {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("gherkinLine", step.keyword() + " " + step.text());
            node.put("scenarioName", scenarioName);
            node.put("scenarioIndex", scenarioIndex);
            node.put("featureName", featureName);

            BddParser.ParsedScenario parsed = parser.parse(step.text());
            if (parsed.steps().size() == 1 && parsed.steps().get(0).recognized()) {
                BddParser.ParsedStep ps = parsed.steps().get(0);
                node.put("action", ps.action());
                node.set("args", objectMapper.valueToTree(ps.args()));
            } else {
                node.put("action", "unresolved");
            }
            resolved.add(node);
        }
    }

    private StepAst substitute(StepAst step, Map<String, String> row) {
        String text = step.text();
        for (Map.Entry<String, String> e : row.entrySet()) {
            text = text.replace("<" + e.getKey() + ">", e.getValue());
        }
        return new StepAst(step.keyword(), step.rawKeyword(), text, step.lineNumber());
    }
}
