package com.webevaluator.aipipeline.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.ai.gateway.model.EffectiveConfig;
import com.webevaluator.ai.gateway.service.AiModelService;
import com.webevaluator.ai.gateway.service.SmartConfigService;
import com.webevaluator.aipipeline.port.AiScenarioBackend;
import com.webevaluator.aipipeline.port.JobDataPort;
import com.webevaluator.aipipeline.port.RagSearchPort;
import com.webevaluator.aipipeline.port.StepDescriber;
import com.webevaluator.core.scenario.ScenarioContext;
import com.webevaluator.core.scenario.ScenarioResult;
import com.webevaluator.core.scenario.ScenarioStep;
import com.webevaluator.credentials.CredentialType;
import com.webevaluator.uiactions.CredentialApplier;
import com.webevaluator.uiactions.PlaywrightActions;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AiScenarioPipeline {

    private static final List<String> DANGEROUS_KEYWORDS = List.of(
            "logout", "log out", "sign out", "signout", "выйти", "выход",
            "удалить", "delete", "remove", "очистить", "clear",
            "оплатить", "pay", "checkout", "оформить заказ", "оформить",
            "подать заявку", "send", "отправить", "reset", "сбросить",
            "deactivate", "disable", "archive", "архив"
    );

    private final AiModelService aiModelService;
    private final SmartConfigService smartConfigService;
    private final RagSearchPort ragSearchPort;
    private final JobDataPort jobDataPort;
    private final PostRunService postRunService;
    private final CredentialApplier credentialApplier;
    private final ObjectMapper objectMapper;

    public ScenarioResult execute(ScenarioContext context, AiScenarioBackend backend) {
        String configSource;
        String effectiveConfig = context.getScenarioConfig();
        List<String> ragReferenceJobIds = new ArrayList<>();
        String pageSignature = null;

        // 1. Парсим входной конфиг
        JsonNode cfg;
        try {
            cfg = objectMapper.readTree(context.getScenarioConfig() == null ? "{}" : context.getScenarioConfig());
        } catch (Exception e) {
            log.warn("AI pipeline: bad scenarioConfig: {}", e.getMessage());
            cfg = objectMapper.createObjectNode();
        }

        JsonNode aiOpts = cfg.path("aiOptions");
        boolean seedRun = cfg.has("seed") && !cfg.get("seed").isNull();

        String username = context.getUsername();
        String comment = jobDataPort.findComment(context.getJobId()).orElse(null);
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

        // 2. Отдельный браузер → pageSignature
        try (PlaywrightActions pre = new PlaywrightActions()) {
            pre.setTimeouts(3000, 30000);
            credentialApplier.applyHeaders(pre, context.getCredential());
            pre.navigate(context.getTargetUrl());
            pre.waitForLoadState("domcontentloaded");
            if (context.getCredential() != null && context.getCredential().getType() == CredentialType.FORM_LOGIN) {
                credentialApplier.applyForm(pre, context.getCredential());
            }
            pageSignature = pre.collectPageSignature();
            log.info("AI pipeline: pageSignature collected ({} chars)", pageSignature != null ? pageSignature.length() : 0);
        } catch (Exception e) {
            log.warn("AI pipeline: failed to collect pageSignature: {}", e.getMessage());
        }

        // 3. RAG-поиск
        List<RagSearchPort.RagMatch> ragMatches = List.of();
        if (useRag && embeddingModelId != null && username != null) {
            try {
                AiModelConfig embeddingCfg = aiModelService.getDecryptedConfig(username, UUID.fromString(embeddingModelId));
                UUID userId = jobDataPort.findUserId(context.getJobId()).orElse(null);
                if (userId == null) {
                    log.warn("AI pipeline: userId not found in job, RAG search skipped");
                } else {
                    String queryText = buildQueryText(pageSignature, comment);
                    ragMatches = ragSearchPort.findSimilarJobs(
                            embeddingCfg, userId, embeddingCfg.slug(), queryText, threshold, 3);
                    log.info("AI pipeline: RAG found {} matches (threshold={}, userId={})",
                            ragMatches.size(), threshold, userId);
                }
            } catch (Exception e) {
                log.warn("AI pipeline: RAG search failed: {}", e.getMessage());
            }
        }

        // 4. Pre-run (BDD-specific через backend.preRun, fallback на monkey smartConfigService)
        String backendPreRunConfig = null;
        if ((smartPre || fuzzInputs) && username != null) {
            try {
                List<String> ragExamples = loadRagExamples(ragMatches);
                List<String> dangerousTexts = extractDangerousTexts(pageSignature);
                backendPreRunConfig = backend.preRun(new AiScenarioBackend.PreRunInput(
                        context.getScenarioConfig(), aiOpts, pageSignature, comment,
                        ragExamples, dangerousTexts, username));
            } catch (Exception e) {
                log.warn("AI pipeline: backend preRun failed: {}", e.getMessage());
            }
        }

        EffectiveConfig ec = null;
        if (backendPreRunConfig == null
                && (smartPre || fuzzInputs) && llmModelId != null && username != null) {
            try {
                AiModelConfig llmCfg = aiModelService.getDecryptedConfig(
                        username, UUID.fromString(llmModelId));
                List<String> ragExamples = loadRagExamples(ragMatches);
                List<String> dangerousTexts = extractDangerousTexts(pageSignature);
                ec = smartConfigService.plan(llmCfg, pageSignature, comment, ragExamples,
                        dangerousTexts, context.getScenarioConfig(), smartPre, fuzzInputs);
            } catch (Exception e) {
                log.warn("AI pipeline: LLM Pre-run failed: {}", e.getMessage());
            }
        }

        // 5. Собираем effectiveConfig + configSource
        boolean ragFound = !ragMatches.isEmpty();

        if (backendPreRunConfig != null) {
            effectiveConfig = backendPreRunConfig;
            configSource = seedRun ? "SEED_RUN" : (ragFound ? "AI_WITH_RAG" : "AI_ZERO_SHOT");
            for (var m : ragMatches) ragReferenceJobIds.add(m.jobId().toString());
        } else if (ec != null) {
            effectiveConfig = backend.mergeConfig(cfg, aiOpts, ec);
            configSource = seedRun ? "SEED_RUN" : (ragFound ? "AI_WITH_RAG" : "AI_ZERO_SHOT");
            for (var m : ragMatches) ragReferenceJobIds.add(m.jobId().toString());
        } else if (ragFound && !seedRun) {
            effectiveConfig = loadBestMatchConfig(ragMatches.get(0).jobId());
            configSource = "RAG_DIRECT_MATCH";
            ragReferenceJobIds.add(ragMatches.get(0).jobId().toString());
        } else {
            configSource = seedRun ? "SEED_RUN" : "DEFAULT_SAFE";
            effectiveConfig = context.getScenarioConfig();
            if (seedRun) for (var m : ragMatches) ragReferenceJobIds.add(m.jobId().toString());
        }

        // 6. During-run
        context.setEffectiveConfig(effectiveConfig);
        context.setPageSignature(pageSignature);
        AiModelConfig duringRunVlm = resolveDuringRunVlm(aiOpts, username);
        AiScenarioBackend.BaseRun baseRun = backend.runBase(context, aiOpts, duringRunVlm, username != null);
        ScenarioResult base = baseRun.result();

        // 7. Post-run
        StepDescriber describer = backend.stepDescriber();
        List<ScenarioStep> finalSteps = base.getSteps();
        boolean finalGoal = base.isGoalAchieved();
        String aiSummary = null;
        byte[] finalShotBytes = baseRun.finalScreenshot();

        AiModelConfig vlmCfgPost = null;
        if (vlmFailureValidation || vlmGoalCheck) {
            if (vlmModelId != null && username != null) {
                try {
                    vlmCfgPost = aiModelService.getDecryptedConfig(username, UUID.fromString(vlmModelId));
                } catch (Exception e) {
                    log.warn("AI pipeline: failed to get VLM config for post-run: {}", e.getMessage());
                }
            }
        }
        AiModelConfig llmCfgPost = null;
        if (reproducibleReportPostRun && llmModelId != null && username != null) {
            try {
                llmCfgPost = aiModelService.getDecryptedConfig(username, UUID.fromString(llmModelId));
            } catch (Exception e) {
                log.warn("AI pipeline: failed to get LLM config for post-run: {}", e.getMessage());
            }
        }

        if (vlmCfgPost != null) {
            if (vlmFailureValidation) {
                try {
                    var reasons = postRunService.validateFailedSteps(vlmCfgPost, finalSteps, describer);
                    finalSteps = backend.applyFailureReasons(finalSteps, reasons);
                } catch (Exception e) {
                    log.warn("AI pipeline: post-run VLM validation failed: {}", e.getMessage());
                }
            }
            if (vlmGoalCheck && comment != null && !comment.isBlank() && finalShotBytes != null) {
                try {
                    var gr = postRunService.checkGoal(vlmCfgPost, finalShotBytes, comment);
                    if (gr != null) {
                        finalGoal = gr.goalAchieved();
                        log.info("AI pipeline: VLM goal-check → goalAchieved={}, reason={}",
                                gr.goalAchieved(), gr.reason());
                    }
                } catch (Exception e) {
                    log.warn("AI pipeline: post-run goal-check failed: {}", e.getMessage());
                }
            }
        }

        if (llmCfgPost != null && reproducibleReportPostRun) {
            try {
                aiSummary = postRunService.compressToSummary(llmCfgPost, finalSteps, comment, configSource, describer);
            } catch (Exception e) {
                log.warn("AI pipeline: post-run LLM summary failed: {}", e.getMessage());
            }
        }

        return ScenarioResult.builder()
                .totalSteps(finalSteps != null ? finalSteps.size() : base.getTotalSteps())
                .errorCount(base.getErrorCount())
                .goalAchieved(finalGoal)
                .seed(base.getSeed())
                .steps(finalSteps != null ? finalSteps : base.getSteps())
                .pageSignature(pageSignature)
                .configSource(configSource)
                .ragReferenceJobIds(ragReferenceJobIds)
                .effectiveConfig(effectiveConfig)
                .aiSummary(aiSummary)
                .finalScreenshotUrl(base.getFinalScreenshotUrl())
                .build();
    }

    private AiModelConfig resolveDuringRunVlm(JsonNode aiOpts, String username) {
        if (username == null) return null;
        String vlmModelId = aiOpts.path("vlmModelId").asText(null);
        if (!aiOpts.path("vlmDuringRunAudit").asBoolean(false) || vlmModelId == null || vlmModelId.isBlank()) {
            return null;
        }
        try {
            return aiModelService.getDecryptedConfig(username, UUID.fromString(vlmModelId));
        } catch (Exception e) {
            log.warn("AI pipeline: failed to resolve VLM config: {}", e.getMessage());
            return null;
        }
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

    private List<String> loadRagExamples(List<RagSearchPort.RagMatch> matches) {
        List<String> out = new ArrayList<>();
        for (var m : matches) {
            try {
                jobDataPort.findRequestParams(m.jobId()).ifPresent(out::add);
            } catch (Exception ignored) {}
        }
        return out;
    }

    private String loadBestMatchConfig(UUID jobId) {
        return jobDataPort.findRequestParams(jobId)
                .orElseThrow(() -> new IllegalStateException("Best match job not found: " + jobId));
    }
}
