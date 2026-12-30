package com.webevaluator.scenario.monkey;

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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Slf4j
@Component
@RequiredArgsConstructor
public class MonkeyAiBackend implements AiScenarioBackend {

    private static final StepDescriber DESCRIBER = new StepDescriber() {
        @Override
        public String action(ScenarioStep step) {
            return step instanceof MonkeyScenarioStep ms ? ms.getAction() : null;
        }

        @Override
        public String target(ScenarioStep step) {
            return step instanceof MonkeyScenarioStep ms ? ms.getTarget() : null;
        }
    };

    private final MonkeyScenarioEngine baseEngine;
    private final ChatService chatService;
    private final ObjectMapper objectMapper;

    @Override
    public StepDescriber stepDescriber() {
        return DESCRIBER;
    }

    @Override
    public BaseRun runBase(ScenarioContext context, JsonNode aiOpts, AiModelConfig duringRunVlm, boolean withHook) {
        if (!withHook) {
            return new BaseRun(baseEngine.execute(context), null);
        }
        int auditInterval = aiOpts.path("vlmAuditStepInterval").asInt(15);
        int maxAudits = aiOpts.path("vlmMaxAudits").asInt(6);
        MonkeyAiDuringRunHook hook = new MonkeyAiDuringRunHook(duringRunVlm, auditInterval, maxAudits,
                chatService, context.getArtifactUploader(), context.getJobId(), objectMapper);
        ScenarioResult result = baseEngine.executeWithHook(context, hook);
        return new BaseRun(result, hook.getFinalScreenshotBytes());
    }

    @Override
    public String mergeConfig(JsonNode origCfg, JsonNode aiOpts, EffectiveConfig ec) {
        boolean smartPre = aiOpts.path("smartConfigPreRun").asBoolean(false);
        boolean fuzzInputs = aiOpts.path("fuzzInputs").asBoolean(false);
        try {
            ObjectNode root = origCfg.deepCopy();
            if (smartPre && ec.weights() != null) {
                if (ec.weights().clickWeight() != null) root.put("clickWeight", ec.weights().clickWeight());
                if (ec.weights().typeWeight() != null) root.put("typeWeight", ec.weights().typeWeight());
                if (ec.weights().scrollWeight() != null) root.put("scrollWeight", ec.weights().scrollWeight());
                if (ec.weights().keyboardWeight() != null) root.put("keyboardWeight", ec.weights().keyboardWeight());
                if (ec.weights().doubleClickWeight() != null) root.put("doubleClickWeight", ec.weights().doubleClickWeight());
                if (ec.weights().navigationWeight() != null) root.put("navigationWeight", ec.weights().navigationWeight());
            }
            if (smartPre && ec.blacklistSelectors() != null && !ec.blacklistSelectors().isEmpty()) {
                Set<String> merged = new HashSet<>();
                if (root.has("blacklistSelectors") && root.get("blacklistSelectors").isArray()) {
                    root.get("blacklistSelectors").forEach(n -> merged.add(n.asText()));
                }
                merged.addAll(ec.blacklistSelectors());
                ArrayNode arr = objectMapper.createArrayNode();
                merged.forEach(arr::add);
                root.set("blacklistSelectors", arr);
            }
            if (fuzzInputs && ec.fuzzValues() != null && !ec.fuzzValues().isEmpty()) {
                root.set("fuzzValues", objectMapper.valueToTree(ec.fuzzValues()));
            }
            if (ec.reasoning() != null) {
                root.put("reasoning", ec.reasoning());
            }
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            log.warn("Failed to merge effectiveConfig: {}", e.getMessage());
            return origCfg.toString();
        }
    }

    @Override
    public List<ScenarioStep> applyFailureReasons(List<ScenarioStep> steps,
                                                  List<PostRunService.StepFailureReason> reasons) {
        List<ScenarioStep> out = new ArrayList<>(steps);
        for (PostRunService.StepFailureReason r : reasons) {
            ScenarioStep step = out.get(r.index());
            if (!(step instanceof MonkeyScenarioStep ms)) continue;
            List<String> newErrors = new ArrayList<>(ms.getErrors() != null ? ms.getErrors() : List.of());
            newErrors.add("[VLM] " + r.reason());
            out.set(r.index(), ms.toBuilder().errors(newErrors).build());
        }
        return out;
    }
}
