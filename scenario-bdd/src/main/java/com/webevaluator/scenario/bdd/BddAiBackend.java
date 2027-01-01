package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.ai.gateway.model.EffectiveConfig;
import com.webevaluator.ai.gateway.service.AiModelService;
import com.webevaluator.ai.gateway.service.ChatService;
import com.webevaluator.aipipeline.port.AiScenarioBackend;
import com.webevaluator.aipipeline.port.StepDescriber;
import com.webevaluator.aipipeline.service.PostRunService;
import com.webevaluator.auth.repository.UserRepository;
import com.webevaluator.core.domain.DefinitionSource;
import com.webevaluator.core.domain.StepDefinitionRegistryEntry;
import com.webevaluator.core.domain.StepType;
import com.webevaluator.core.domain.User;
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

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class BddAiBackend implements AiScenarioBackend {

    private static final String PROMPT_VERSION = "bdd-ai-plan-v1";

    private static final StepDescriber DESCRIBER = new StepDescriber() {
        @Override
        public String action(ScenarioStep step) {
            return step instanceof BddScenarioStep bs ? bs.getAction() : null;
        }

        @Override
        public String target(ScenarioStep step) {
            return step instanceof BddScenarioStep bs ? bs.getGherkinLine() : null;
        }

        @Override
        public boolean isBdd() {
            return true;
        }
    };

    private final BddScenarioEngine baseEngine;
    private final BddParser parser;
    private final ChatService chatService;
    private final ObjectMapper objectMapper;
    private final AiModelService aiModelService;
    private final StepDefinitionRegistryService registryService;
    private final UserRepository userRepository;

    @Override
    public StepDescriber stepDescriber() {
        return DESCRIBER;
    }

    @Override
    public BaseRun runBase(ScenarioContext context, JsonNode aiOpts, AiModelConfig duringRunVlm, boolean withHook) {
        preProcessGherkin(context, aiOpts);

        if (!withHook) {
            return new BaseRun(baseEngine.execute(context), null);
        }
        int auditInterval = aiOpts.path("vlmAuditStepInterval").asInt(15);
        int maxAudits = aiOpts.path("vlmMaxAudits").asInt(6);
        boolean finalScreenshot = aiOpts.path("finalScreenshot").asBoolean(false);
        BddAiDuringRunHook hook = new BddAiDuringRunHook(duringRunVlm, auditInterval, maxAudits,
                finalScreenshot,
                chatService, context.getArtifactUploader(), context.getJobId(), objectMapper);
        ScenarioResult result = baseEngine.executeWithHook(context, hook);
        result.setFinalScreenshotUrl(hook.getFinalScreenshotUrl());
        return new BaseRun(result, hook.getFinalScreenshotBytes());
    }

    @Override
    public String mergeConfig(JsonNode origCfg, JsonNode aiOpts, EffectiveConfig ec) {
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

    @Override
    public String preRun(PreRunInput input) {
        boolean smartPre = input.aiOpts().path("smartConfigPreRun").asBoolean(false);
        boolean fuzzInputs = input.aiOpts().path("fuzzInputs").asBoolean(false);
        if (!smartPre && !fuzzInputs) return null;
        if (input.username() == null) return null;

        String llmModelIdStr = input.aiOpts().path("llmModelId").asText(null);
        if (llmModelIdStr == null || llmModelIdStr.isBlank()) return null;

        AiModelConfig llmConfig;
        try {
            llmConfig = aiModelService.getDecryptedConfig(
                    input.username(), UUID.fromString(llmModelIdStr));
        } catch (Exception e) {
            log.warn("BDD pre-run: cannot resolve LLM config: {}", e.getMessage());
            return null;
        }

        try {
            JsonNode origCfg = objectMapper.readTree(
                    input.scenarioConfig() == null ? "{}" : input.scenarioConfig());
            String gherkin = origCfg.path("gherkinText").asText(null);
            if (gherkin == null || gherkin.isBlank()) {
                gherkin = origCfg.path("stepsText").asText(null);
            }
            if (gherkin == null || gherkin.isBlank()) return null;

            FeatureAst ast = parser.parseFeature(gherkin);
            if (ast.scenarios().isEmpty()) return null;

            List<String> outlineNames = new ArrayList<>();
            for (ScenarioAst sc : ast.scenarios()) {
                if (sc.outline()) outlineNames.add(sc.name());
            }
            if (outlineNames.isEmpty()) {
                // fuzz/smart pre-run без Outline не имеет смысла
                return null;
            }

            String userPrompt = buildPreRunPrompt(gherkin, input.pageSignature(),
                    input.comment(), smartPre, fuzzInputs, outlineNames);

            String raw = chatService.chatJson(llmConfig,
                    "Ты QA-инженер. Возвращай строго JSON без markdown-обёрток.", userPrompt);
            String cleaned = stripFences(raw);
            JsonNode result = objectMapper.readTree(cleaned);

            JsonNode additional = result.path("additionalExamples");
            if (!additional.isObject() || additional.isEmpty()) {
                return null;
            }

            ObjectNode filtered = objectMapper.createObjectNode();
            var it = additional.fields();
            while (it.hasNext()) {
                var e = it.next();
                if (e.getValue().isArray()) filtered.set(e.getKey(), e.getValue());
            }
            if (filtered.isEmpty()) return null;

            ObjectNode outCfg = origCfg.deepCopy();
            outCfg.set("additionalExamples", filtered);
            log.info("BDD pre-run: generated additionalExamples for {} outline(s)", filtered.size());
            return objectMapper.writeValueAsString(outCfg);

        } catch (Exception e) {
            log.warn("BDD pre-run failed: {}", e.getMessage());
            return null;
        }
    }

    private String buildPreRunPrompt(String gherkin, String pageSignature, String comment,
                                     boolean smartPre, boolean fuzzInputs, List<String> outlineNames) {
        StringBuilder sb = new StringBuilder();
        sb.append("Analyze the BDD Gherkin scenario and generate additional Examples rows.\n\n");
        sb.append("Gherkin:\n").append(gherkin).append("\n\n");
        if (pageSignature != null) {
            sb.append("Page signature:\n").append(pageSignature).append("\n\n");
        }
        if (comment != null) {
            sb.append("User's goal/comment: ").append(comment).append("\n\n");
        }
        sb.append("Outline scenario names: ").append(outlineNames).append("\n\n");
        if (smartPre) {
            sb.append("Propose additional Examples rows that make sense: edge cases, common user mistakes, ");
            sb.append("typical variations of input values.\n");
        }
        if (fuzzInputs) {
            sb.append("Also generate malicious and edge-case values for placeholder columns: ");
            sb.append("SQL injection (' OR 1=1 --), XSS (<script>alert(1)</script>), emoji, ");
            sb.append("very long strings (>500 chars), empty string, unicode, RTL text.\n");
        }
        sb.append("\nReturn ONLY raw JSON:\n");
        sb.append("{\"additionalExamples\": {\"<outline scenario name>\": [{\"<col>\": \"<val>\"}, ...]}, ");
        sb.append("\"reasoning\": \"...\"}\n");
        sb.append("If no additional rows needed, return {\"additionalExamples\": {}}.\n");
        return sb.toString();
    }

    // ------------------------------------------------------------------ pre-run

    private void preProcessGherkin(ScenarioContext context, JsonNode aiOpts) {
        try {
            String rawCfg = context.getEffectiveConfig() != null
                    ? context.getEffectiveConfig()
                    : context.getScenarioConfig();
            JsonNode origCfg = objectMapper.readTree(rawCfg == null ? "{}" : rawCfg);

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

            boolean enableAiStepGeneration = aiOpts.path("enableAiStepGeneration").asBoolean(false);
            boolean registryMyOnly = aiOpts.path("registryMyOnly").asBoolean(false);
            String llmModelIdStr = aiOpts.path("llmModelId").asText(null);
            String username = context.getUsername();
            String pageSignature = context.getPageSignature();

            UUID userId = null;
            if (username != null) {
                userId = userRepository.findByUsername(username).map(User::getId).orElse(null);
            }

            UUID llmModelUuid = null;
            AiModelConfig llmConfig = null;
            if (enableAiStepGeneration && llmModelIdStr != null && !llmModelIdStr.isBlank() && username != null) {
                try {
                    llmModelUuid = UUID.fromString(llmModelIdStr);
                    llmConfig = aiModelService.getDecryptedConfig(username, llmModelUuid);
                } catch (Exception e) {
                    log.warn("BDD AI pre-run: cannot resolve LLM config: {}", e.getMessage());
                    llmModelUuid = null;
                    llmConfig = null;
                }
            }

            List<ObjectNode> resolved = new ArrayList<>();
            int scenarioIndex = 0;
            for (ScenarioAst sc : ast.scenarios()) {
                if (sc.outline() && !sc.examples().isEmpty()) {
                    List<Map<String, String>> allRows = new ArrayList<>();
                    for (ExamplesAst ex : sc.examples()) allRows.addAll(ex.rows());

                    // Добавляем строки из additionalExamples (pre-run).
                    // Фильтруем: только array-значения (LLM может положить "reasoning" внутрь).
                    JsonNode additional = origCfg.path("additionalExamples");
                    if (additional.isObject()) {
                        JsonNode extra = additional.path(sc.name());
                        if (extra.isArray()) {
                            for (JsonNode row : extra) {
                                if (!row.isObject()) continue;
                                Map<String, String> rowMap = new java.util.LinkedHashMap<>();
                                var it = row.fields();
                                while (it.hasNext()) {
                                    var e = it.next();
                                    rowMap.put(e.getKey(), e.getValue().asText());
                                }
                                allRows.add(rowMap);
                            }
                        }
                    }

                    for (Map<String, String> row : allRows) {
                        List<StepAst> expanded = new ArrayList<>(ast.background());
                        for (StepAst s : sc.steps()) expanded.add(substitute(s, row));
                        addScenarioSteps(resolved, sc.name(), scenarioIndex++, ast.name(), expanded,
                                userId, llmConfig, llmModelUuid,
                                enableAiStepGeneration, registryMyOnly, pageSignature);
                    }
                } else {
                    List<StepAst> all = new ArrayList<>(ast.background());
                    all.addAll(sc.steps());
                    addScenarioSteps(resolved, sc.name(), scenarioIndex++, ast.name(), all,
                            userId, llmConfig, llmModelUuid,
                            enableAiStepGeneration, registryMyOnly, pageSignature);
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
                                  String featureName, List<StepAst> steps,
                                  UUID userId, AiModelConfig llmConfig, UUID llmModelUuid,
                                  boolean enableAiStepGeneration, boolean registryMyOnly,
                                  String pageSignature) {
        for (StepAst step : steps) {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("gherkinLine", step.keyword() + " " + step.text());
            node.put("scenarioName", scenarioName);
            node.put("scenarioIndex", scenarioIndex);
            node.put("featureName", featureName);

            // 1. Legacy parser (bdd-steps.json)
            BddParser.ParsedScenario parsed = parser.parse(step.text());
            if (parsed.steps().size() == 1 && parsed.steps().get(0).recognized()) {
                BddParser.ParsedStep ps = parsed.steps().get(0);
                node.put("action", ps.action());
                node.set("args", objectMapper.valueToTree(ps.args()));
                resolved.add(node);
                continue;
            }

            StepType stepType = toStepType(step.keyword());

            // 2. Registry cache (AI_GENERATED)
            Optional<StepDefinitionRegistryEntry> cached =
                    registryService.lookup(step.text(), stepType, userId, registryMyOnly);
            if (cached.isPresent() && cached.get().getSource() == DefinitionSource.AI_GENERATED) {
                StepDefinitionRegistryEntry e = cached.get();
                node.put("action", "plan");
                node.set("args", objectMapper.valueToTree(Map.of("plan", e.getDefinitionRef())));
                registryService.touch(e.getId());
                resolved.add(node);
                continue;
            }

            // 3. AI generation
            if (enableAiStepGeneration && llmConfig != null) {
                String plan = tryGeneratePlan(step, llmConfig, pageSignature);
                if (plan != null) {
                    node.put("action", "plan");
                    node.set("args", objectMapper.valueToTree(Map.of("plan", plan)));
                    if (userId != null) {
                        try {
                            registryService.save(userId, step.text(), stepType,
                                    DefinitionSource.AI_GENERATED, plan,
                                    new BigDecimal("0.800"), PROMPT_VERSION,
                                    llmModelUuid, 1);
                        } catch (Exception e) {
                            log.warn("Failed to cache AI plan: {}", e.getMessage());
                        }
                    }
                    resolved.add(node);
                    continue;
                }
            }

            // 4. Unresolved
            node.put("action", "unresolved");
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

    private StepType toStepType(String keyword) {
        return switch (keyword) {
            case "Given" -> StepType.Given;
            case "When" -> StepType.When;
            case "Then" -> StepType.Then;
            default -> StepType.When;
        };
    }

    private String tryGeneratePlan(StepAst step, AiModelConfig llmConfig, String pageSignature) {
        String systemPrompt = "Ты QA-инженер. Возвращай строго JSON без markdown-обёрток.";

        StringBuilder userPrompt = new StringBuilder();
        userPrompt.append("Generate a Playwright action plan for the following BDD step.\n");
        userPrompt.append("Step: ").append(step.keyword()).append(" ").append(step.text()).append("\n\n");

        if (pageSignature != null && !pageSignature.isBlank()) {
            userPrompt.append("Current page context (use real selectors and texts from this JSON):\n");
            userPrompt.append(pageSignature).append("\n\n");
        }

        userPrompt.append("""
                IMPORTANT RULES:
                1. Each Scenario / Examples row is INDEPENDENT — after the previous row the page
                   may be at any URL. The target URL is opened by the engine only once before the
                   FIRST Scenario. Do not assume you are on the target URL.
                2. For a step like "пользователь открыл главную страницу \\"https://example.com\\""
                   / "user is on page X" — generate a "navigate" to that URL:
                   {"version": 1, "actions": [{"type": "navigate", "url": "https://example.com"}]}
                3. For a step like "URL страницы содержит Y" / "URL contains Y" — use
                   {"type": "expect", "condition": "urlContains", "expected": "Y"}
                4. For a step like "URL страницы равен Y" — use
                   {"type": "expect", "condition": "url", "expected": "Y"}
                3. For a step like "URL страницы содержит Y" / "URL contains Y",
                   use: {"type": "expect", "condition": "urlContains", "expected": "Y"}
                4. For a step like "URL страницы равен Y", use:
                   {"type": "expect", "condition": "url", "expected": "Y"}
                5. For "нажимает на кнопку/ссылку «Z»" / "clicks Z" — use "click" with
                   selector="text=Z" (Playwright text selector) or a real selector from page context.
                
                Use only selectors that actually exist in the page context above. Prefer stable selectors:
                - text=<button or link text>  (for clickable elements with visible text)
                - data-testid=... if present in page context
                - [href="..."] for links
                - tag like h1, button, input, a
                
                Return ONLY raw JSON (no markdown fences):
                {"version": 1, "actions": [
                  {"type": "click", "selector": "text=Get Started"},
                  {"type": "expect", "selector": "h1", "condition": "visible"}
                ]}
                
                Available action types:
                - click, doubleClick, hover: {"type":"...","selector":"..."}
                - type: {"type":"type","selector":"...","text":"..."}
                - pressKey: {"type":"pressKey","selector":"...","key":"Enter"}
                - pressEnter, goBack, reload: no extra fields
                - navigate: {"type":"navigate","url":"https://..."}
                - selectOption: {"type":"selectOption","selector":"...","value":"..."}
                - check, uncheck: {"type":"check","selector":"..."}
                - dragAndDrop: {"type":"dragAndDrop","source":"...","target":"..."}
                - scroll: {"type":"scroll","dx":0,"dy":400}
                - waitForLoadState: {"type":"waitForLoadState","state":"networkidle"}
                - wait: {"type":"wait","ms":500}
                - expect (visibility): {"type":"expect","selector":"...","condition":"visible"}
                - expect (text): {"type":"expect","selector":"...","condition":"text","expected":"..."}
                - expect (exact URL): {"type":"expect","condition":"url","expected":"https://example.com/path"}
                - expect (URL contains): {"type":"expect","condition":"urlContains","expected":"/docs"}
                """);

        try {
            String raw = chatService.chatJson(llmConfig, systemPrompt, userPrompt.toString());
            String cleaned = stripFences(raw);
            JsonNode root = objectMapper.readTree(cleaned);
            JsonNode actions = root.path("actions");
            if (!actions.isArray() || actions.isEmpty()) {
                return null;
            }
            return cleaned;
        } catch (Exception e) {
            log.warn("LLM plan generation failed: {}", e.getMessage());
            return null;
        }
    }

    private String stripFences(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.startsWith("```")) {
            int nl = t.indexOf('\n');
            if (nl > 0) t = t.substring(nl + 1);
            if (t.endsWith("```")) t = t.substring(0, t.length() - 3);
        }
        return t.trim();
    }
}