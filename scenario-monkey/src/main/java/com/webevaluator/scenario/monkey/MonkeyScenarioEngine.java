package com.webevaluator.scenario.monkey;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.credentials.CredentialType;
import com.webevaluator.core.scenario.ScenarioContext;
import com.webevaluator.core.scenario.ScenarioEngine;
import com.webevaluator.core.scenario.ScenarioResult;
import com.webevaluator.core.scenario.ScenarioStep;
import com.webevaluator.uiactions.CredentialApplier;
import com.webevaluator.uiactions.PlaywrightActions;
import com.webevaluator.core.storage.ArtifactUploader;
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
        PlaywrightActions playwright = new PlaywrightActions();
        MonkeyConfig config = parseConfig(context.getScenarioConfig());
        List<ScenarioStep> steps = new ArrayList<>();

        // 1. Инициализация Seed
        long actualSeed = (config.getSeed() != null) ? config.getSeed() : new Random().nextLong();
        Random random = new Random(actualSeed);
        log.info("Monkey started with seed: {} (throttle: {}ms)", actualSeed, config.getThrottleMs());

        long startTime = System.currentTimeMillis();
        long maxDurationMillis = config.getMaxDurationSeconds() * 1000L;

        try {
            credentialApplier.applyHeaders(playwright, context.getCredential());
            playwright.navigate(context.getTargetUrl());
            playwright.waitForLoadState("networkidle");
            log.info("Opened page: {}", context.getTargetUrl());

            if (context.getCredential() != null && context.getCredential().getType() == CredentialType.FORM_LOGIN) {
                credentialApplier.applyForm(playwright, context.getCredential());
            }

            for (int i = 1; i <= config.getTotalActions(); i++) {
                // Проверяем лимит времени
                if (System.currentTimeMillis() - startTime > maxDurationMillis) {
                    log.info("Reached max duration limit after {} actions", i - 1);
                    break;
                }

                // Передаем random в метод performAction
                MonkeyScenarioStep step = performAction(playwright, random, i, config, context.getJobId(), context.getArtifactUploader());
                steps.add(step);

                log.info("Step {}: {} on {} - {}",
                        step.getStepNumber(), step.getAction(), step.getTarget(), step.getStatus());

                // 2. Throttle (пауза между действиями)
                if (config.getThrottleMs() > 0) {
                    try {
                        Thread.sleep(config.getThrottleMs());
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }

            int errorCount = steps.stream()
                    .filter(s -> !s.getErrors().isEmpty())
                    .mapToInt(s -> s.getErrors().size())
                    .sum();

            // 3. Возвращаем Seed в результат
            return ScenarioResult.builder()
                    .totalSteps(steps.size())
                    .errorCount(errorCount)
                    .goalAchieved(errorCount == 0)
                    .seed(actualSeed) // <--- Сохраняем seed
                    .steps(steps)
                    .build();

        } catch (Exception e) {
            log.error("Monkey scenario failed", e);
            steps.add(MonkeyScenarioStep.builder()
                    .stepNumber(steps.size() + 1)
                    .action("fatal_error")
                    .target("")
                    .status("failed")
                    .timestamp(OffsetDateTime.now())
                    .errors(List.of(e.getMessage()))
                    .build());

            return ScenarioResult.builder()
                    .totalSteps(steps.size())
                    .errorCount(1)
                    .goalAchieved(false)
                    .seed(actualSeed)
                    .steps(steps)
                    .build();
        } finally {
            try {
                playwright.close();
            } catch (Exception ignored) {}
        }
    }

    // Добавили Random в аргументы
    private MonkeyScenarioStep performAction(PlaywrightActions playwright, Random random, int stepNumber, MonkeyConfig config, UUID jobId, ArtifactUploader uploader) {
        List<String> errors = new ArrayList<>();
        String action = "";
        String target = "";
        String status = "success";

        try {
            List<String> selectors = playwright.findInteractiveElements();
            if (selectors.isEmpty()) {
                action = "scroll";
                target = "window";
                playwright.scroll(0, random.nextInt(1000));
            } else {
                String selector = selectors.get(random.nextInt(selectors.size()));
                target = selector;

                String elementType = playwright.getElementType(selector);

                if (elementType.equals("input") || elementType.equals("textarea")) {
                    // Всегда type для полей ввода
                    action = "type";
                    String randomText = playwright.generateRandomText();
                    playwright.type(selector, randomText);
                    // Enter с вероятностью 50%
                    if (random.nextBoolean()) {
                        playwright.pressEnter();
                    }
                } else {
                    // Для кнопок/ссылок — взвешенный выбор
                    int rand = random.nextInt(100);
                    if (rand < config.getClickWeight()) {
                        action = "click";
                        playwright.clickWithForce(selector);
                    } else if (rand < config.getClickWeight() + config.getTypeWeight()) {
                        action = "type";
                        playwright.type(selector, playwright.generateRandomText());
                    } else {
                        action = "scroll";
                        playwright.scroll(0, random.nextInt(500));
                    }
                }
            }

            playwright.waitForLoadState("domcontentloaded");

        } catch (Exception e) {
            // Игнорируем ошибки клика (элемент мог исчезнуть)
            log.debug("Action skipped: {}", e.getMessage());
            if (action.isEmpty()) {
                action = "unknown";  // чтобы не было пустых действий в отчёте
            }
            status = "skipped";
        }

        // Проверяем JS-ошибки страницы
        List<String> pageErrors = playwright.getPageErrors().stream()
                .map(e -> e.getMessage())
                .toList();
        if (!pageErrors.isEmpty()) {
            errors.addAll(pageErrors);
            status = "failed";
            playwright.clearErrors();
        }

        String screenshotUrl = null;
        if ("failed".equals(status) && uploader != null) {
            try {
                byte[] screenshot = playwright.takeScreenshot();
                String filename = "step_" + stepNumber + "_screenshot.png";
                screenshotUrl = uploader.uploadArtifact(jobId.toString(), filename, screenshot);
            } catch (Exception e) {
                log.warn("Screenshot upload failed for step {}: {}", stepNumber, e.getMessage());
            }
        }

        return MonkeyScenarioStep.builder()
                .stepNumber(stepNumber)
                .action(action)
                .target(target)
                .status(status)
                .timestamp(OffsetDateTime.now())
                .errors(errors)
                .screenshotUrl(screenshotUrl)
                .build();
    }

    private MonkeyConfig parseConfig(String configJson) {
        try {
            return objectMapper.readValue(configJson, MonkeyConfig.class);
        } catch (Exception e) {
            log.warn("Failed to parse config, using defaults: {}", e.getMessage());
            return new MonkeyConfig();
        }
    }
}