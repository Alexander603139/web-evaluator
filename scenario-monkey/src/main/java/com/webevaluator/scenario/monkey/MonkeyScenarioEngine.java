package com.webevaluator.scenario.monkey;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.aipipeline.port.DuringRunHook;
import com.webevaluator.credentials.CredentialType;
import com.webevaluator.core.scenario.ScenarioContext;
import com.webevaluator.core.scenario.ScenarioEngine;
import com.webevaluator.core.scenario.ScenarioResult;
import com.webevaluator.core.scenario.ScenarioStep;
import com.webevaluator.uiactions.CredentialApplier;
import com.webevaluator.uiactions.PlaywrightActions;
import com.webevaluator.core.storage.ArtifactUploader;

import java.net.URI;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

@Slf4j
@Component
@RequiredArgsConstructor
public class MonkeyScenarioEngine implements ScenarioEngine {

    private final ObjectMapper objectMapper;
    private final CredentialApplier credentialApplier;

    @Override
    public ScenarioResult execute(ScenarioContext context) {
        return executeWithHook(context, null);
    }

    @Override
    public boolean supportsSeed() {
        return true;
    }

    public ScenarioResult executeWithHook(ScenarioContext context, DuringRunHook hook) {
        PlaywrightActions playwright = new PlaywrightActions();
        String cfgJson = context.getEffectiveConfig() != null
                ? context.getEffectiveConfig()
                : context.getScenarioConfig();
        MonkeyConfig config = parseConfig(cfgJson);

        // Применяем таймаут из конфига
        playwright.setTimeouts(config.getElementTimeoutMs(), config.getNavigationTimeoutMs());

        List<ScenarioStep> steps = new ArrayList<>();

        // Список для защиты от зацикливания (храним последние 5 целей)
        List<String> recentTargets = new ArrayList<>();

        long actualSeed = (config.getSeed() != null) ? config.getSeed() : new Random().nextLong();
        Random random = new Random(actualSeed);
        log.info("Monkey started with seed: {} (throttle: {}ms)", actualSeed, config.getThrottleMs());

        long startTime = System.currentTimeMillis();
        long maxDurationMillis = config.getMaxDurationSeconds() * 1000L;
        String allowedDomain = "";

        try {
            allowedDomain = new URI(context.getTargetUrl()).getHost();
            credentialApplier.applyHeaders(playwright, context.getCredential());
            playwright.navigate(context.getTargetUrl());
            playwright.waitForLoadState("domcontentloaded");

            if (context.getCredential() != null && context.getCredential().getType() == CredentialType.FORM_LOGIN) {
                credentialApplier.applyForm(playwright, context.getCredential());
            }

            for (int i = 1; i <= config.getTotalActions(); i++) {
                if (System.currentTimeMillis() - startTime > maxDurationMillis) {
                    log.info("Reached max duration limit");
                    break;
                }

                MonkeyScenarioStep step = performAction(playwright, random, i, config, context.getJobId(), context.getArtifactUploader(), recentTargets);

                // --- НАЧАЛО ИСПРАВЛЕННОЙ ФАЗЫ 4 ---
                if (config.isStayOnDomain()) {
                    String currentUrl = playwright.getCurrentUrl();

                    // Если мы на странице ошибки (chrome-error://) или about:blank, принудительно возвращаемся на стартовый URL
                    if (currentUrl == null || !currentUrl.startsWith("http")) {
                        log.warn("Browser is on an error/blank page ({}). Forcing navigate back to target.", currentUrl);
                        playwright.navigate(context.getTargetUrl());
                        playwright.waitForLoadState("domcontentloaded");

                        List<String> outOfBoundsErrors = new ArrayList<>(step.getErrors());
                        outOfBoundsErrors.add("Browser lost domain (error page). Returned to " + allowedDomain);
                        step = step.toBuilder().status("skipped").errors(outOfBoundsErrors).build();
                    } else {
                        try {
                            String currentHost = new URI(currentUrl).getHost();
                            boolean isSameDomain = currentHost != null && (
                                    currentHost.equals(allowedDomain) ||
                                            currentHost.equals("www." + allowedDomain) ||
                                            allowedDomain.equals("www." + currentHost)
                            );

                            if (!isSameDomain) {
                                log.info("Went out of domain ({} -> {}). Going back.", allowedDomain, currentHost);
                                playwright.goBack();
                                playwright.waitForLoadState("domcontentloaded");

                                List<String> outOfBoundsErrors = new ArrayList<>(step.getErrors());
                                outOfBoundsErrors.add("Out of domain bounds. Redirected back to " + allowedDomain);
                                step = step.toBuilder().status("skipped").errors(outOfBoundsErrors).build();
                            }
                        } catch (Exception e) {
                            log.warn("Failed to parse URL: {}", currentUrl);
                        }
                    }
                }
                // --- КОНЕЦ ИСПРАВЛЕННОЙ ФАЗЫ 4 ---

                steps.add(step); // ВАЖНО: добавляем шаг в список ТОЛЬКО ПОСЛЕ проверки домена

                if (hook != null) {
                    try {
                        List<ScenarioStep> extras = hook.afterStep(i, playwright);
                        if (extras != null && !extras.isEmpty()) steps.addAll(extras);
                    } catch (Exception e) {
                        log.warn("DuringRunHook failed at step {}: {}", i, e.getMessage());
                    }
                }

                // Обработка stopOnFailure
                if ("failed".equals(step.getStatus()) && config.isStopOnFailure()) {
                    log.warn("Stopping monkey early due to failure (stopOnFailure=true)");
                    break;
                }

                if (config.getThrottleMs() > 0) {
                    Thread.sleep(config.getThrottleMs());
                }
            }

            // Считаем ошибкой только шаги со статусом failed
            int errorCount = (int) steps.stream().filter(s -> "failed".equals(s.getStatus())).count();

            return ScenarioResult.builder()
                    .totalSteps(steps.size())
                    .errorCount(errorCount)
                    .goalAchieved(errorCount == 0)
                    .seed(actualSeed)
                    .steps(steps)
                    .build();

        } catch (Exception e) {
            log.error("Monkey scenario failed", e);
            steps.add(MonkeyScenarioStep.builder().stepNumber(steps.size() + 1).action("fatal_error").status("failed").errors(List.of(e.getMessage())).build());
            return ScenarioResult.builder().totalSteps(steps.size()).errorCount(1).goalAchieved(false).seed(actualSeed).steps(steps).build();
        } finally {
            if (hook != null) {
                try {
                    hook.onBeforeClose(playwright);
                } catch (Exception e) {
                    log.warn("onBeforeClose failed: {}", e.getMessage());
                }
            }
            try {
                playwright.close();
            } catch (Exception ignored) {
            }
        }
    }

    private MonkeyScenarioStep performAction(PlaywrightActions playwright, Random random, int stepNumber, MonkeyConfig config, UUID jobId, ArtifactUploader uploader, List<String> recentTargets) {
        List<String> errors = new ArrayList<>();
        String action = "unknown";
        String target = "";
        String status = "success";
        String inputValue = null;
        try {
            // Вычисляем сумму весов
            int totalWeight = config.getClickWeight() + config.getTypeWeight() + config.getScrollWeight() + config.getKeyboardWeight() + config.getDoubleClickWeight() + config.getNavigationWeight();
            int roll = random.nextInt(totalWeight);

            // Получаем ВСЕ интерактивные элементы один раз
            List<String> allElements = playwright.findInteractiveElements(config.getBlacklistSelectors());

            if (roll < config.getClickWeight()) {
                action = "click";
                // Фильтруем и исключаем недавние цели
                List<String> clickables = allElements.stream()
                        .filter(s -> !s.startsWith("input") && !s.startsWith("textarea"))
                        .filter(s -> !recentTargets.contains(s)) // <--- АНТИ-ПОВТОР
                        .toList();

                if (!clickables.isEmpty()) {
                    target = clickables.get(random.nextInt(clickables.size()));
                    playwright.clickWithForce(target);

                    // Запоминаем цель
                    recentTargets.add(target);
                    if (recentTargets.size() > 5) recentTargets.remove(0);
                } else {
                    // Если всё отфильтровали или нет элементов — делаем скролл
                    action = "scroll_drag";
                    playwright.scroll(0, random.nextInt(500));
                }
            } else if (roll < config.getClickWeight() + config.getTypeWeight()) {
                action = "type";
                List<String> inputs = allElements.stream()
                        .filter(s -> s.startsWith("input") || s.startsWith("textarea"))
                        .filter(s -> !recentTargets.contains(s)) // <--- АНТИ-ПОВТОР
                        .toList();

                if (!inputs.isEmpty()) {
                    target = inputs.get(random.nextInt(inputs.size()));
                    String val = pickFuzzValue(config, random, playwright);
                    playwright.type(target, val);
                    inputValue = val;
                    if (random.nextBoolean()) playwright.pressEnter();

                    recentTargets.add(target);
                    if (recentTargets.size() > 5) recentTargets.remove(0);
                } else {
                    action = "type_skipped_no_inputs";
                }
            } else if (roll < config.getClickWeight() + config.getTypeWeight() + config.getScrollWeight()) {
                action = "scroll_drag";
                if (random.nextBoolean()) {
                    playwright.scroll(0, random.nextInt(1000) - 500);
                } else {
                    // Случайный драг (свайп)
                    playwright.dragMouse(100, 100, 100 + random.nextInt(300), 100 + random.nextInt(300));
                }
            } else if (roll < config.getClickWeight() + config.getTypeWeight() + config.getScrollWeight() + config.getKeyboardWeight()) {
                action = "keyboard";
                playwright.pressRandomKey();
            } else if (roll < config.getClickWeight() + config.getTypeWeight() + config.getScrollWeight() + config.getKeyboardWeight() + config.getDoubleClickWeight()) {
                action = "double_click";
                List<String> clickables = allElements.stream()
                        .filter(s -> !s.startsWith("input") && !s.startsWith("textarea"))
                        .filter(s -> !recentTargets.contains(s))
                        .toList();

                if (!clickables.isEmpty()) {
                    target = clickables.get(random.nextInt(clickables.size()));
                    playwright.doubleClickWithForce(target);

                    recentTargets.add(target);
                    if (recentTargets.size() > 5) recentTargets.remove(0);
                } else {
                    action = "double_click_skipped_no_elements";
                }
            } else {
                action = "navigation";
                if (random.nextBoolean()) playwright.goBack();
                else playwright.reload();
            }

            playwright.waitForLoadState("domcontentloaded");
        } catch (Exception e) {
            log.debug("Action skipped: {}", e.getMessage());
            status = "skipped";
        }

        List<String> pageErrors = playwright.getPageErrors().stream().map(e -> e.getMessage()).toList();
        if (!pageErrors.isEmpty()) {
            errors.addAll(pageErrors);
            status = "failed";
            playwright.clearErrors();
        }

        MonkeyScenarioStep step = MonkeyScenarioStep.builder()
                .stepNumber(stepNumber).action(action).target(target).status(status)
                .timestamp(OffsetDateTime.now()).errors(errors)
                .inputValue(inputValue)
                .build();
        if ("failed".equals(status) && uploader != null) {
            try {
                String filename = "step_" + stepNumber + "_screenshot.png";
                String url = uploader.uploadArtifact(jobId.toString(), filename, playwright.takeScreenshot());
                step = step.toBuilder().screenshotUrl(url).screenshotFile(filename).build();
            } catch (Exception e) {
                log.warn("Screenshot upload failed: {}", e.getMessage());
            }
        }
        return step;
    }

    private MonkeyConfig parseConfig(String configJson) {
        try {
            return objectMapper.readValue(configJson, MonkeyConfig.class);
        } catch (Exception e) {
            log.warn("Failed to parse config: {}", e.getMessage());
            return new MonkeyConfig();
        }
    }

    private String pickFuzzValue(MonkeyConfig config, Random random, PlaywrightActions playwright) {
        if (config.getFuzzValues() != null && !config.getFuzzValues().isEmpty()) {
            List<String> all = new ArrayList<>();
            config.getFuzzValues().values().forEach(all::addAll);
            if (!all.isEmpty()) return all.get(random.nextInt(all.size()));
        }
        return playwright.generateRandomText();
    }
}