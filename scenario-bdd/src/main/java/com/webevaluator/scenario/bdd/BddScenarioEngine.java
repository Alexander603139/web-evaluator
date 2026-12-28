package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.core.scenario.ScenarioContext;
import com.webevaluator.core.scenario.ScenarioEngine;
import com.webevaluator.core.scenario.ScenarioResult;
import com.webevaluator.core.scenario.ScenarioStep;
import com.webevaluator.credentials.CredentialType;
import com.webevaluator.uiactions.CredentialApplier;
import com.webevaluator.uiactions.PlaywrightActions;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;

@Slf4j
@Component
@RequiredArgsConstructor
public class BddScenarioEngine implements ScenarioEngine {

    private final BddParser parser;
    private final ObjectMapper objectMapper;
    private final CredentialApplier credentialApplier;

    @Override
    public boolean supportsSeed() {
        return true;
    }

    @Override
    public ScenarioResult execute(ScenarioContext context) {
        BddScenarioConfig config = parseConfig(context.getScenarioConfig());
        BddParser.ParsedScenario scenario = parser.parse(config.getStepsText());
        if (scenario.steps().isEmpty()) {
            throw new IllegalStateException("нет шагов");
        }
        long actualSeed = config.getSeed() != null ? config.getSeed() : new Random().nextLong();

        PlaywrightActions playwright = new PlaywrightActions();
        playwright.setTimeouts(config.getElementTimeoutMs(), config.getNavigationTimeoutMs());

        List<ScenarioStep> steps = new ArrayList<>();
        try {
            credentialApplier.applyHeaders(playwright, context.getCredential());
            playwright.navigate(context.getTargetUrl());
            playwright.waitForLoadState("domcontentloaded");

            if (context.getCredential() != null && context.getCredential().getType() == CredentialType.FORM_LOGIN) {
                credentialApplier.applyForm(playwright, context.getCredential());
            }

            long startTime = System.currentTimeMillis();
            long maxDurationMillis = config.getMaxDurationSeconds() * 1000L;
            for (BddParser.ParsedStep ps : scenario.steps()) {
                if (System.currentTimeMillis() - startTime > maxDurationMillis) {
                    log.info("BDD reached max duration limit");
                    steps.add(BddScenarioStep.builder()
                            .stepNumber(steps.size() + 1).action("timeout").status("failed")
                            .errors(List.of("Превышено максимальное время выполнения: "
                                    + config.getMaxDurationSeconds() + " с"))
                            .timestamp(OffsetDateTime.now())
                            .build());
                    break;
                }
                BddScenarioStep step = runStep(steps.size() + 1, ps, playwright, context);
                steps.add(step);
                if ("failed".equals(step.getStatus()) && config.isStopOnFailure()) {
                    log.warn("BDD stopped early due to failure (stopOnFailure=true)");
                    break;
                }
                if (config.getThrottleMs() > 0) {
                    throttle(config.getThrottleMs());
                }
            }
        } catch (Exception e) {
            log.error("BDD scenario failed", e);
            steps.add(BddScenarioStep.builder()
                    .stepNumber(steps.size() + 1)
                    .action("fatal_error")
                    .status("failed")
                    .errors(List.of(String.valueOf(e.getMessage())))
                    .timestamp(OffsetDateTime.now())
                    .build());
        } finally {
            try {
                playwright.close();
            } catch (Exception ignored) {
            }
        }

        int errorCount = (int) steps.stream().filter(s -> "failed".equals(s.getStatus())).count();

        return ScenarioResult.builder()
                .totalSteps(steps.size())
                .errorCount(errorCount)
                .goalAchieved(errorCount == 0)
                .seed(actualSeed)
                .steps(steps)
                .build();
    }

    private BddScenarioStep runStep(int n, BddParser.ParsedStep ps, PlaywrightActions playwright,
                                    ScenarioContext context) {
        OffsetDateTime now = OffsetDateTime.now();
        if (!ps.recognized()) {
            String reason = ps.reason() != null ? ps.reason() : "Шаг не распознан";
            return BddScenarioStep.builder()
                    .stepNumber(n).gherkinLine(ps.line()).action(ps.action()).args(ps.args())
                    .timestamp(now).status("failed").errors(List.of(reason))
                    .build();
        }

        Map<String, String> args = ps.args();
        String expected = args.get("expected");
        String actual = null;
        String status = "success";
        List<String> errors = List.of();
        String screenshotUrl = null;
        String screenshotFile = null;

        try {
            Check check = perform(ps.action(), args, playwright);
            if (check != null) {
                expected = check.expected();
                actual = check.actual();
                if (!expected.equals(actual)) {
                    throw new IllegalStateException(
                            "ожидалось «" + expected + "», получено «" + actual + "»");
                }
            }
            playwright.waitForLoadState("domcontentloaded");
        } catch (RuntimeException e) {
            log.debug("BDD step {} failed: {}", n, e.getMessage());
            status = "failed";
            errors = List.of(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());

            if (context.getArtifactUploader() != null) {
                try {
                    String filename = "step_" + n + "_screenshot.png";
                    screenshotUrl = context.getArtifactUploader().uploadArtifact(
                            context.getJobId().toString(), filename, playwright.takeScreenshot());
                    screenshotFile = filename;
                } catch (Exception ex) {
                    log.warn("Screenshot upload failed: {}", ex.getMessage());
                }
            }
        }

        return BddScenarioStep.builder()
                .stepNumber(n).gherkinLine(ps.line()).action(ps.action()).args(ps.args())
                .timestamp(now).status(status).errors(errors)
                .expected(expected).actual(actual)
                .screenshotUrl(screenshotUrl).screenshotFile(screenshotFile)
                .build();
    }

    private static void throttle(int ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private record Check(String expected, String actual) {}

    private Check perform(String action, Map<String, String> a, PlaywrightActions pw) {
        switch (action) {
            case "click" -> pw.click(a.get("target"));
            case "doubleClick" -> pw.doubleClick(a.get("target"));
            case "hover" -> pw.hover(a.get("target"));
            case "fill" -> pw.fill(a.get("selector"), a.get("text"));
            case "pressKey" -> pw.pressKey(a.get("selector"), a.get("key"));
            case "pressEnter" -> pw.pressEnter();
            case "selectOption" -> pw.selectOption(a.get("selector"), a.get("value"));
            case "check" -> pw.check(a.get("target"));
            case "uncheck" -> pw.uncheck(a.get("target"));
            case "dragAndDrop" -> pw.dragAndDrop(a.get("source"), a.get("target"));
            case "scroll" -> pw.scroll(Integer.parseInt(a.get("dx")), Integer.parseInt(a.get("dy")));
            case "goBack" -> pw.goBack();
            case "reload" -> pw.reload();
            case "waitForLoadState" -> pw.waitForLoadState(a.get("state"));
            case "wait" -> pw.waitForTimeout(Integer.parseInt(a.get("ms")));
            case "assertTitle" -> {
                return new Check(a.get("expected"), Objects.toString(pw.getTitle(), "").trim());
            }
            case "assertUrl" -> {
                return new Check(a.get("expected"), Objects.toString(pw.getCurrentUrl(), "").trim());
            }
            case "assertText" -> {
                return new Check(a.get("expected"),
                        Objects.toString(pw.textContent(a.get("selector")), "").trim());
            }
            case "assertInputValue" -> {
                return new Check(a.get("expected"),
                        Objects.toString(pw.inputValue(a.get("selector")), ""));
            }
            case "assertVisible" -> {
                pw.waitForVisible(a.get("selector"));
                return new Check("виден", "виден");
            }
            default -> throw new IllegalStateException("Неизвестное действие: " + action);
        }
        return null;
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
        BddScenarioConfig c = new BddScenarioConfig();
        c.setStepsText(trimmed);
        return c;
    }
}
