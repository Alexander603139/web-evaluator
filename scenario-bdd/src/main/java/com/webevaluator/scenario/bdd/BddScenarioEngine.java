package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.aipipeline.port.DuringRunHook;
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
    private final BddPlanExecutor planExecutor;

    @Override
    public boolean supportsSeed() {
        return true;
    }

    @Override
    public ScenarioResult execute(ScenarioContext context) {
        return executeWithHook(context, null);
    }

    public ScenarioResult executeWithHook(ScenarioContext context, DuringRunHook hook) {
        String cfgJson = context.getEffectiveConfig() != null
                ? context.getEffectiveConfig()
                : context.getScenarioConfig();
        BddScenarioConfig config = parseConfig(cfgJson);

        List<BddScenarioConfig.ResolvedStep> stepsPlan = prepareSteps(config);
        if (stepsPlan.isEmpty()) {
            throw new IllegalStateException("нет шагов");
        }
        long actualSeed = config.getSeed() != null ? config.getSeed() : new Random().nextLong();

        PlaywrightActions playwright = new PlaywrightActions();
        playwright.setTimeouts(config.getElementTimeoutMs(), config.getNavigationTimeoutMs());

        List<ScenarioStep> steps = new ArrayList<>();
        int mainStepCounter = 0;

        try {
            credentialApplier.applyHeaders(playwright, context.getCredential());
            playwright.navigate(context.getTargetUrl());
            playwright.waitForLoadState("domcontentloaded");

            if (context.getCredential() != null && context.getCredential().getType() == CredentialType.FORM_LOGIN) {
                credentialApplier.applyForm(playwright, context.getCredential());
            }

            long startTime = System.currentTimeMillis();
            long maxDurationMillis = config.getMaxDurationSeconds() * 1000L;

            for (BddScenarioConfig.ResolvedStep rs : stepsPlan) {
                if (System.currentTimeMillis() - startTime > maxDurationMillis) {
                    log.info("BDD reached max duration limit");
                    steps.add(BddScenarioStep.builder()
                            .stepNumber(mainStepCounter + 1).action("timeout").status("failed")
                            .errors(List.of("Превышено максимальное время выполнения: "
                                    + config.getMaxDurationSeconds() + " с"))
                            .timestamp(OffsetDateTime.now())
                            .featureName(config.getFeatureName())
                            .build());
                    break;
                }

                mainStepCounter++;
                BddScenarioStep step = runStep(mainStepCounter, rs, playwright, context, config.getFeatureName());
                steps.add(step);

                if (hook != null) {
                    try {
                        List<ScenarioStep> extras = hook.afterStep(mainStepCounter, playwright);
                        if (extras != null && !extras.isEmpty()) steps.addAll(extras);
                    } catch (Exception e) {
                        log.warn("DuringRunHook failed at step {}: {}", mainStepCounter, e.getMessage());
                    }
                }

                if ("failed".equals(step.getStatus()) && config.isStopOnFailure()) {
                    log.warn("BDD stopped early due to failure (stopOnFailure=true)");
                    break;
                }
                if (config.getThrottleMs() > 0) throttle(config.getThrottleMs());
            }
        } catch (Exception e) {
            log.error("BDD scenario failed", e);
            steps.add(BddScenarioStep.builder()
                    .stepNumber(mainStepCounter + 1)
                    .action("fatal_error")
                    .status("failed")
                    .errors(List.of(String.valueOf(e.getMessage())))
                    .timestamp(OffsetDateTime.now())
                    .featureName(config.getFeatureName())
                    .build());
        } finally {
            if (hook != null) {
                try { hook.onBeforeClose(playwright); }
                catch (Exception e) { log.warn("onBeforeClose failed: {}", e.getMessage()); }
            }
            try { playwright.close(); } catch (Exception ignored) {}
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

    private List<BddScenarioConfig.ResolvedStep> prepareSteps(BddScenarioConfig config) {
        if (config.getResolvedSteps() != null && !config.getResolvedSteps().isEmpty()) {
            return config.getResolvedSteps();
        }
        // fallback: pre-processor не отработал → legacy BDD-путь
        String text = config.getStepsText() != null ? config.getStepsText() : config.getGherkinText();
        if (text == null || text.isBlank()) return List.of();
        BddParser.ParsedScenario scenario = parser.parse(text);
        List<BddScenarioConfig.ResolvedStep> out = new ArrayList<>();
        for (BddParser.ParsedStep ps : scenario.steps()) {
            BddScenarioConfig.ResolvedStep rs = new BddScenarioConfig.ResolvedStep();
            rs.setAction(ps.recognized() ? ps.action() : "unresolved");
            rs.setArgs(ps.args());
            rs.setGherkinLine(ps.line());
            out.add(rs);
        }
        return out;
    }

    private BddScenarioStep runStep(int n, BddScenarioConfig.ResolvedStep rs, PlaywrightActions playwright,
                                    ScenarioContext context, String defaultFeatureName) {
        OffsetDateTime now = OffsetDateTime.now();
        String gherkinLine = rs.getGherkinLine();
        String featureName = rs.getFeatureName() != null ? rs.getFeatureName() : defaultFeatureName;

        if ("unresolved".equals(rs.getAction())) {
            String reason = isBddAi(context)
                    ? "Шаг не распознан. Добавьте команду в bdd-steps.json или включите AI-генерацию шагов (enableAiStepGeneration)."
                    : "Шаг не распознан. Проверьте команду в bdd-steps.json.";
            return BddScenarioStep.builder()
                    .stepNumber(n).gherkinLine(gherkinLine).action("unresolved").args(rs.getArgs())
                    .timestamp(now).status("failed").errors(List.of(reason))
                    .featureName(featureName).scenarioName(rs.getScenarioName())
                    .scenarioIndex(rs.getScenarioIndex())
                    .build();
        }

        Map<String, String> args = rs.getArgs() != null ? rs.getArgs() : Map.of();
        String expected = args.get("expected");
        String actual = null;
        String status = "success";
        List<String> errors = List.of();
        String screenshotUrl = null;
        String screenshotFile = null;

        try {
            Check check = perform(rs.getAction(), args, playwright);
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
                .stepNumber(n).gherkinLine(gherkinLine).action(rs.getAction()).args(rs.getArgs())
                .timestamp(now).status(status).errors(errors)
                .expected(expected).actual(actual)
                .screenshotUrl(screenshotUrl).screenshotFile(screenshotFile)
                .featureName(featureName).scenarioName(rs.getScenarioName())
                .scenarioIndex(rs.getScenarioIndex())
                .build();
    }

    private boolean isBddAi(ScenarioContext context) {
        String cfg = context.getEffectiveConfig() != null
                ? context.getEffectiveConfig()
                : context.getScenarioConfig();
        if (cfg == null || cfg.isBlank()) return false;
        try {
            return objectMapper.readTree(cfg).has("aiOptions");
        } catch (Exception e) {
            return false;
        }
    }

    private static void throttle(int ms) {
        try { Thread.sleep(ms); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private record Check(String expected, String actual) {}

    private Check perform(String action, Map<String, String> a, PlaywrightActions pw) {
        switch (action) {
            case "plan" -> {
                String planJson = a.get("plan");
                BddPlanExecutor.ExecResult res = planExecutor.execute(planJson, pw);
                return res != null ? new Check(res.expected(), res.actual()) : null;
            }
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