package com.webevaluator.orchestrator.scenario;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.ai.gateway.service.ChatService;
import com.webevaluator.core.scenario.ScenarioStep;
import com.webevaluator.core.storage.ArtifactUploader;
import com.webevaluator.scenario.monkey.DuringRunHook;
import com.webevaluator.scenario.monkey.MonkeyScenarioStep;
import com.webevaluator.uiactions.ImageDHash;
import com.webevaluator.uiactions.PlaywrightActions;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Slf4j
@RequiredArgsConstructor
public class MonkeyAiDuringRunHook implements DuringRunHook {

    private static final int HAMMING_THRESHOLD = 5;
    private static final int LOOP_BREAKER_THRESHOLD = 5;
    private static final int MAX_LOOP_BREAKERS = 3;

    private final AiModelConfig vlmConfig;   // может быть null → VLM-аудит выключен
    private final int auditInterval;
    private final int maxVisionAudits;
    private final ChatService chatService;
    private final ArtifactUploader uploader;
    private final UUID jobId;
    private final ObjectMapper objectMapper;

    private int auditsUsed = 0;
    private long lastDHash = -1;
    private String lastDomHashForAudit = null;

    private String lastDomHashForLoop = null;
    private String lastUrl = null;
    private int unchangedSteps = 0;
    private int loopBreakersUsed = 0;

    @lombok.Getter private byte[] finalScreenshotBytes;
    @lombok.Getter private String finalScreenshotUrl;

    @Override
    public List<ScenarioStep> afterStep(int stepNumber, PlaywrightActions playwright) {
        List<ScenarioStep> added = new ArrayList<>();
        try {
            String domHash = playwright.getDomHash();
            String url = playwright.getCurrentUrl();

            // 1. VLM-аудит
            if (vlmConfig != null && auditInterval > 0
                    && stepNumber % auditInterval == 0 && auditsUsed < maxVisionAudits) {
                tryVlmAudit(stepNumber, playwright, added, domHash, url);
            }

            // 2. Loop breaker
            tryLoopBreaker(stepNumber, playwright, added, domHash, url);
        } catch (Exception e) {
            log.warn("MonkeyAiDuringRunHook failed at step {}: {}", stepNumber, e.getMessage());
        }
        return added;
    }

    private void tryVlmAudit(int stepNumber, PlaywrightActions playwright,
                             List<ScenarioStep> added, String domHash, String url) {
        try {
            byte[] png = playwright.takeViewportScreenshot();
            long dhash = ImageDHash.compute(png);

            boolean sameAsLast = lastDHash != -1
                    && ImageDHash.hammingDistance(dhash, lastDHash) <= HAMMING_THRESHOLD
                    && Objects.equals(domHash, lastDomHashForAudit);
            if (sameAsLast) {
                log.debug("VLM audit skipped (same screen) at step {}", stepNumber);
                return;
            }

            lastDHash = dhash;
            lastDomHashForAudit = domHash;
            auditsUsed++;

            String prompt = buildAuditPrompt(url);
            String raw = chatService.chatVisionJson(vlmConfig, prompt, png);
            JsonNode resp = objectMapper.readTree(raw);

            boolean isBroken = resp.path("isBroken").asBoolean(false);
            String reason = resp.path("reason").asText("");

            MonkeyScenarioStep auditStep = MonkeyScenarioStep.builder()
                    .stepNumber(stepNumber * 100 + 1)
                    .action("visual_audit")
                    .target(url != null ? url : "")
                    .status(isBroken ? "failed" : "passed")
                    .timestamp(OffsetDateTime.now())
                    .errors(isBroken && !reason.isBlank() ? List.of(reason) : List.of())
                    .build();

            if (isBroken && uploader != null) {
                try {
                    String filename = "audit_" + stepNumber + "_screenshot.png";
                    String urlShot = uploader.uploadArtifact(jobId.toString(), filename, png);
                    auditStep = auditStep.toBuilder().screenshotUrl(urlShot).screenshotFile(filename).build();
                } catch (Exception e) {
                    log.warn("Audit screenshot upload failed: {}", e.getMessage());
                }
            }
            added.add(auditStep);
            log.info("VLM audit at step {}: isBroken={}, reason={}", stepNumber, isBroken, reason);
        } catch (Exception e) {
            log.warn("VLM audit failed at step {}: {}", stepNumber, e.getMessage());
            added.add(MonkeyScenarioStep.builder()
                    .stepNumber(stepNumber * 100 + 1)
                    .action("visual_audit")
                    .target("")
                    .status("skipped")
                    .timestamp(OffsetDateTime.now())
                    .errors(List.of("VLM audit failed: " + e.getMessage()))
                    .build());
        }
    }

    private void tryLoopBreaker(int stepNumber, PlaywrightActions playwright,
                                List<ScenarioStep> added, String domHash, String url) {
        if (Objects.equals(domHash, lastDomHashForLoop) && Objects.equals(url, lastUrl)) {
            unchangedSteps++;
        } else {
            unchangedSteps = 0;
            lastDomHashForLoop = domHash;
            lastUrl = url;
        }

        if (unchangedSteps >= LOOP_BREAKER_THRESHOLD && loopBreakersUsed < MAX_LOOP_BREAKERS) {
            loopBreakersUsed++;
            unchangedSteps = 0;
            String action = performEscape(loopBreakersUsed, playwright);
            log.info("Loop breaker #{} at step {} (action={})", loopBreakersUsed, stepNumber, action);

            added.add(MonkeyScenarioStep.builder()
                    .stepNumber(stepNumber * 100 + 2)
                    .action("loop_breaker")
                    .target(action)
                    .status("success")
                    .timestamp(OffsetDateTime.now())
                    .build());
        }
    }

    private String performEscape(int idx, PlaywrightActions playwright) {
        try {
            switch (idx) {
                case 1: playwright.pressEscape(); return "escape";
                case 2: playwright.closeModalIfPresent(); return "close_modal";
                case 3: playwright.goBack(); return "go_back";
                default: playwright.reload(); return "reload";
            }
        } catch (Exception e) {
            log.warn("Escape action #{} failed: {}", idx, e.getMessage());
            return "failed:" + e.getMessage();
        }
    }

    private String buildAuditPrompt(String url) {
        return """
                You are a UI auditor. Below is a viewport screenshot of a web page taken after a random test step.

                Analyze the screenshot for visual defects:
                - overlapping text or elements
                - elements cut off / off-screen
                - empty white page
                - infinite spinner/loader
                - unreadable or overlapping symbols

                Respond ONLY with a JSON object of this exact shape (no markdown, no prose):
                {"isBroken": boolean, "reason": "short explanation in Russian (empty string if isBroken=false)"}

                Page URL: """ + (url != null ? url : "");
    }

    @Override
    public void onBeforeClose(PlaywrightActions playwright) {
        try {
            finalScreenshotBytes = playwright.takeViewportScreenshot();
            if (uploader != null) {
                finalScreenshotUrl = uploader.uploadArtifact(
                        jobId.toString(), "final_screenshot.png", finalScreenshotBytes);
            }
        } catch (Exception e) {
            log.warn("Failed to capture final screenshot: {}", e.getMessage());
        }
    }
}