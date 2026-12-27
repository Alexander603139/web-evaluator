package com.webevaluator.orchestrator.scenario;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.ai.gateway.model.EffectiveConfig;
import com.webevaluator.ai.gateway.service.AiModelService;
import com.webevaluator.ai.gateway.service.ChatService;
import com.webevaluator.ai.gateway.service.SmartConfigService;
import com.webevaluator.core.domain.Job;
import com.webevaluator.core.scenario.ScenarioContext;
import com.webevaluator.core.scenario.ScenarioEngine;
import com.webevaluator.orchestrator.service.PostRunService;
import com.webevaluator.core.scenario.ScenarioResult;
import com.webevaluator.core.scenario.ScenarioStep;
import com.webevaluator.orchestrator.repository.JobRepository;
import com.webevaluator.orchestrator.service.RagIndexService;
import com.webevaluator.scenario.monkey.DuringRunHook;
import com.webevaluator.scenario.monkey.MonkeyScenarioEngine;
import com.webevaluator.credentials.CredentialType;
import com.webevaluator.uiactions.CredentialApplier;
import com.webevaluator.uiactions.PlaywrightActions;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Component("monkey_aiScenarioEngine")
@RequiredArgsConstructor
public class MonkeyAiScenarioEngine implements ScenarioEngine {

    private static final List<String> DANGEROUS_KEYWORDS = List.of(
            "logout", "log out", "sign out", "signout", "выйти", "выход",
            "удалить", "delete", "remove", "очистить", "clear",
            "оплатить", "pay", "checkout", "оформить заказ", "оформить",
            "подать заявку", "send", "отправить", "reset", "сбросить",
            "deactivate", "disable", "archive", "архив"
    );

    private final MonkeyScenarioEngine baseEngine;
    private final AiModelService aiModelService;
    private final SmartConfigService smartConfigService;
    private final RagIndexService ragIndexService;
    private final JobRepository jobRepository;
    private final ObjectMapper objectMapper;
    private final ChatService chatService;
    private final PostRunService postRunService;
    private final CredentialApplier credentialApplier;

    @Override
    public ScenarioResult execute(ScenarioContext context) {
        String configSource;
        String effectiveConfig = context.getScenarioConfig();
        List<String> ragReferenceJobIds = new ArrayList<>();
        String pageSignature = null;

        // 1. Парсим входной конфиг
        JsonNode cfg;
        try {
            cfg = objectMapper.readTree(context.getScenarioConfig() == null ? "{}" : context.getScenarioConfig());
        } catch (Exception e) {
            log.warn("Bad scenarioConfig for MONKEY_AI: {}", e.getMessage());
            cfg = objectMapper.createObjectNode();
        }

        JsonNode aiOpts = cfg.path("aiOptions");
        Long seed = cfg.has("seed") && !cfg.get("seed").isNull() ? cfg.get("seed").asLong() : null;

        // 2. Seed → SEED_REPLAY (никаких AI/RAG)
        if (seed != null) {
            log.info("MONKEY_AI: seed present ({}), Pre-run skipped (SEED_REPLAY)", seed);
            context.setEffectiveConfig(null);  // использует оригинальный config
            ScenarioResult base = baseEngine.execute(context);
            return withMeta(base, null, "SEED_REPLAY", List.of(), null);
        }

        String username = context.getUsername();
        String comment = loadComment(context.getJobId());
        boolean useRag = aiOpts.path("useRag").asBoolean(false);
        double threshold = aiOpts.path("ragSimilarityThreshold").asDouble(0.8);
        boolean smartPre = aiOpts.path("smartConfigPreRun").asBoolean(false);
        boolean fuzzInputs = aiOpts.path("fuzzInputs").asBoolean(false);
        String embeddingModelId = aiOpts.path("embeddingModelId").asText(null);
        String llmModelId = aiOpts.path("llmModelId").asText(null);
        String vlmModelId = aiOpts.path("vlmModelId").asText(null);
        boolean vlmFailureValidation = aiOpts.path("vlmFailureValidation").asBoolean(false);
        boolean vlmGoalCheck = aiOpts.path("vlmGoalCheck").asBoolean(false);
        boolean reproducibleReportPostRun = aiOpts.path("reproducibleReportPostRun").asBoolean(false);

        // 3. Отдельный браузер → pageSignature
        try (PlaywrightActions pre = new PlaywrightActions()) {
            pre.setTimeouts(3000, 30000);
            credentialApplier.applyHeaders(pre, context.getCredential());
            pre.navigate(context.getTargetUrl());
            pre.waitForLoadState("domcontentloaded");
            if (context.getCredential() != null && context.getCredential().getType() == CredentialType.FORM_LOGIN) {
                credentialApplier.applyForm(pre, context.getCredential());
            }
            pageSignature = pre.collectPageSignature();
            log.info("MONKEY_AI: pageSignature collected ({} chars)", pageSignature != null ? pageSignature.length() : 0);
        } catch (Exception e) {
            log.warn("MONKEY_AI: failed to collect pageSignature: {}", e.getMessage());
        }

        // 4. RAG-поиск
        List<RagIndexService.RagMatch> ragMatches = List.of();
        AiModelConfig embeddingCfg = null;
        if (useRag && embeddingModelId != null && username != null) {
            try {
                embeddingCfg = aiModelService.getDecryptedConfig(username, UUID.fromString(embeddingModelId));

                // Получаем id пользователя из задачи
                UUID userId = jobRepository.findById(context.getJobId())
                        .map(j -> j.getUser() != null ? j.getUser().getId() : null)
                        .orElse(null);

                if (userId == null) {
                    log.warn("MONKEY_AI: userId not found in job, RAG search skipped");
                } else {
                    String queryText = buildQueryText(pageSignature, comment);
                    ragMatches = ragIndexService.findSimilarJobs(
                            embeddingCfg, userId, embeddingCfg.slug(), queryText, threshold, 3);
                    log.info("MONKEY_AI: RAG found {} matches (threshold={}, userId={})",
                            ragMatches.size(), threshold, userId);
                }
            } catch (Exception e) {
                log.warn("MONKEY_AI: RAG search failed: {}", e.getMessage());
            }
        }

        // 5. LLM Pre-run (веса/blacklist/fuzzValues)
        EffectiveConfig ec = null;
        if ((smartPre || fuzzInputs) && llmModelId != null && username != null) {
            try {
                AiModelConfig llmCfg = aiModelService.getDecryptedConfig(username, UUID.fromString(llmModelId));
                List<String> ragExamples = loadRagExamples(ragMatches);
                List<String> dangerousTexts = extractDangerousTexts(pageSignature);
                ec = smartConfigService.plan(llmCfg, pageSignature, comment, ragExamples, dangerousTexts,
                        context.getScenarioConfig(), smartPre, fuzzInputs);
            } catch (Exception e) {
                log.warn("MONKEY_AI: LLM Pre-run failed: {}", e.getMessage());
            }
        }

        // 6. Собираем effectiveConfig + configSource
        boolean ragFound = !ragMatches.isEmpty();

        if (ec != null) {
            effectiveConfig = mergeEffectiveConfig(cfg, ec, smartPre, fuzzInputs);
            configSource = ragFound ? "AI_WITH_RAG" : "AI_ZERO_SHOT";
            for (var m : ragMatches) ragReferenceJobIds.add(m.jobId().toString());
        } else if (ragFound) {
            // LLM не сработал, но RAG нашёл — берём конфиг best-match
            effectiveConfig = loadBestMatchConfig(ragMatches.get(0).jobId());
            configSource = "RAG_DIRECT_MATCH";
            ragReferenceJobIds.add(ragMatches.get(0).jobId().toString());
        } else {
            configSource = "DEFAULT_SAFE";
            effectiveConfig = context.getScenarioConfig();
        }

        // 7. During-run
        context.setEffectiveConfig(effectiveConfig);

        DuringRunHook hook = buildDuringRunHook(aiOpts, context);
        ScenarioResult base = (hook != null)
                ? baseEngine.executeWithHook(context, hook)
                : baseEngine.execute(context);

        // 8. Post-run
        List<ScenarioStep> finalSteps = base.getSteps();
        boolean finalGoal = base.isGoalAchieved();
        String aiSummary = null;
        byte[] finalShotBytes = null;

        if (hook instanceof MonkeyAiDuringRunHook aiHook) {
            finalShotBytes = aiHook.getFinalScreenshotBytes();
        }

        AiModelConfig vlmCfgPost = null;
        if (vlmFailureValidation || vlmGoalCheck) {
            if (vlmModelId != null && username != null) {
                try {
                    vlmCfgPost = aiModelService.getDecryptedConfig(username, UUID.fromString(vlmModelId));
                } catch (Exception e) {
                    log.warn("MONKEY_AI: failed to get VLM config for post-run: {}", e.getMessage());
                }
            }
        }
        AiModelConfig llmCfgPost = null;
        if (reproducibleReportPostRun && llmModelId != null && username != null) {
            try {
                llmCfgPost = aiModelService.getDecryptedConfig(username, UUID.fromString(llmModelId));
            } catch (Exception e) {
                log.warn("MONKEY_AI: failed to get LLM config for post-run: {}", e.getMessage());
            }
        }

        if (vlmCfgPost != null) {
            if (vlmFailureValidation) {
                try {
                    postRunService.validateFailedSteps(vlmCfgPost, finalSteps);
                } catch (Exception e) {
                    log.warn("MONKEY_AI: post-run VLM validation failed: {}", e.getMessage());
                }
            }
            if (vlmGoalCheck && comment != null && !comment.isBlank() && finalShotBytes != null) {
                try {
                    var gr = postRunService.checkGoal(vlmCfgPost, finalShotBytes, comment);
                    if (gr != null) {
                        finalGoal = gr.goalAchieved();
                        log.info("MONKEY_AI: VLM goal-check → goalAchieved={}, reason={}",
                                gr.goalAchieved(), gr.reason());
                    }
                } catch (Exception e) {
                    log.warn("MONKEY_AI: post-run goal-check failed: {}", e.getMessage());
                }
            }
        }

        if (llmCfgPost != null && reproducibleReportPostRun) {
            try {
                aiSummary = postRunService.compressToSummary(llmCfgPost, finalSteps, comment, configSource);
            } catch (Exception e) {
                log.warn("MONKEY_AI: post-run LLM summary failed: {}", e.getMessage());
            }
        }

        return withPostRun(base, finalSteps, finalGoal, aiSummary, pageSignature, configSource,
                ragReferenceJobIds, effectiveConfig);
    }

    private ScenarioResult withPostRun(ScenarioResult base, List<ScenarioStep> steps, boolean goalAchieved,
                                       String aiSummary, String pageSignature, String configSource,
                                       List<String> ragIds, String effectiveConfig) {
        return ScenarioResult.builder()
                .totalSteps(steps != null ? steps.size() : base.getTotalSteps())
                .errorCount(base.getErrorCount())
                .goalAchieved(goalAchieved)
                .seed(base.getSeed())
                .steps(steps != null ? steps : base.getSteps())
                .pageSignature(pageSignature)
                .configSource(configSource)
                .ragReferenceJobIds(ragIds)
                .effectiveConfig(effectiveConfig)
                .aiSummary(aiSummary)
                .build();
    }

    private DuringRunHook buildDuringRunHook(JsonNode aiOpts, ScenarioContext context) {
        String username = context.getUsername();
        if (username == null) return null;

        boolean vlmDuringRun = aiOpts.path("vlmDuringRunAudit").asBoolean(false);
        int auditInterval = aiOpts.path("vlmAuditStepInterval").asInt(15);
        int maxAudits = aiOpts.path("vlmMaxAudits").asInt(6);
        String vlmModelId = aiOpts.path("vlmModelId").asText(null);

        AiModelConfig vlmConfig = null;
        if (vlmDuringRun && vlmModelId != null && !vlmModelId.isBlank()) {
            try {
                vlmConfig = aiModelService.getDecryptedConfig(username, UUID.fromString(vlmModelId));
            } catch (Exception e) {
                log.warn("MONKEY_AI: failed to resolve VLM config: {}", e.getMessage());
            }
        }
        return new MonkeyAiDuringRunHook(vlmConfig, auditInterval, maxAudits,
                chatService, context.getArtifactUploader(), context.getJobId(), objectMapper);
    }

    private ScenarioResult withMeta(ScenarioResult base, String pageSignature, String configSource,
                                    List<String> ragIds, String effectiveConfig) {
        return ScenarioResult.builder()
                .totalSteps(base.getTotalSteps())
                .errorCount(base.getErrorCount())
                .goalAchieved(base.isGoalAchieved())
                .seed(base.getSeed())
                .steps(base.getSteps())
                .pageSignature(pageSignature)
                .configSource(configSource)
                .ragReferenceJobIds(ragIds)
                .effectiveConfig(effectiveConfig)
                .build();
    }

    private String loadComment(UUID jobId) {
        try {
            return jobRepository.findById(jobId).map(Job::getComment).orElse(null);
        } catch (Exception e) { return null; }
    }

    private String buildQueryText(String pageSignature, String comment) {
        StringBuilder sb = new StringBuilder();
        if (pageSignature != null) sb.append(pageSignature).append("\n");
        if (comment != null) sb.append(comment);
        return sb.toString();
    }

    private List<String> extractDangerousTexts(String pageSignature) {
        if (pageSignature == null) return List.of();
        List<String> out = new ArrayList<>();
        try {
            JsonNode sig = objectMapper.readTree(pageSignature);
            JsonNode texts = sig.path("interactiveTexts");
            if (texts.isArray()) {
                for (JsonNode t : texts) {
                    String s = t.asText("").toLowerCase();
                    for (String kw : DANGEROUS_KEYWORDS) {
                        if (s.contains(kw)) { out.add(t.asText("")); break; }
                    }
                }
            }
        } catch (Exception e) { /* ignore */ }
        return out;
    }

    private List<String> loadRagExamples(List<RagIndexService.RagMatch> matches) {
        List<String> out = new ArrayList<>();
        for (var m : matches) {
            try {
                jobRepository.findById(m.jobId()).ifPresent(j -> {
                    if (j.getRequestParams() != null) out.add(j.getRequestParams());
                });
            } catch (Exception ignored) {}
        }
        return out;
    }

    private String loadBestMatchConfig(UUID jobId) {
        return jobRepository.findById(jobId)
                .map(Job::getRequestParams)
                .orElseThrow(() -> new IllegalStateException("Best match job not found: " + jobId));
    }

    private String mergeEffectiveConfig(JsonNode origCfg, EffectiveConfig ec, boolean smartPre, boolean fuzzInputs) {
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
}