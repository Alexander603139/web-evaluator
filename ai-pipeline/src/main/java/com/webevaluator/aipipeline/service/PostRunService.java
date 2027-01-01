package com.webevaluator.aipipeline.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.ai.gateway.service.ChatService;
import com.webevaluator.aipipeline.port.StepDescriber;
import com.webevaluator.core.scenario.ScenarioStep;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class PostRunService {

    private final ChatService chatService;
    private final ObjectMapper objectMapper;

    public record GoalCheckResult(boolean goalAchieved, String reason) {}

    /** Причина VLM для шага с индексом index в переданном списке. Применяет вызывающая сторона. */
    public record StepFailureReason(int index, String reason) {}

    /** Пройтись по failed-шагам, спросить VLM причину. Список шагов не меняется. */
    public List<StepFailureReason> validateFailedSteps(AiModelConfig vlmConfig, List<ScenarioStep> steps,
                                                       StepDescriber describer) {
        List<StepFailureReason> out = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            ScenarioStep step = steps.get(i);
            if (!"failed".equals(step.getStatus())) continue;
            if ("visual_audit".equals(describer.action(step))) continue;
            if (step.getScreenshotUrl() == null || step.getScreenshotUrl().isBlank()) continue;

            try {
                byte[] png = download(step.getScreenshotUrl());
                if (png == null) continue;

                String prompt = buildValidationPrompt(step, describer);
                String raw = chatService.chatVisionJson(vlmConfig, prompt, png);
                JsonNode resp = objectMapper.readTree(stripFences(raw));

                String reason = resp.path("reason").asText("");
                String hypothesis = resp.path("hypothesis").asText("");
                if (reason.isBlank()) continue;
                String fullReason = hypothesis.isBlank()
                        ? reason
                        : reason + " (гипотеза: " + hypothesis + ")";
                out.add(new StepFailureReason(i, fullReason));

                log.info("Post-run VLM validation step {}: {}", step.getStepNumber(), reason);
            } catch (Exception e) {
                log.warn("Post-run VLM validation failed at step {}: {}", step.getStepNumber(), e.getMessage());
            }
        }
        return out;
    }

    /** Оценка достижения цели по финальному скриншоту. */
    public GoalCheckResult checkGoal(AiModelConfig vlmConfig, byte[] finalScreenshot, String comment) {
        String prompt = """
                You are a QA expert evaluating whether a UI test achieved its goal.
                User's goal/comment: "%s"
                Below is the final screenshot of the page after the test.
                Look at the screenshot and decide: was the goal achieved?
                Return ONLY raw JSON (no markdown fences):
                {"goalAchieved": true|false, "reason": "<1-2 sentences in Russian>"}
                """.formatted(comment == null ? "" : comment);
        try {
            String raw = chatService.chatVisionJson(vlmConfig, prompt, finalScreenshot);
            JsonNode resp = objectMapper.readTree(stripFences(raw));
            boolean goal = resp.path("goalAchieved").asBoolean(false);
            String reason = resp.path("reason").asText("");
            log.info("Post-run VLM goal-check: goalAchieved={}, reason={}", goal, reason);
            return new GoalCheckResult(goal, reason);
        } catch (Exception e) {
            log.warn("Post-run goal-check failed: {}", e.getMessage());
            return null;
        }
    }

    /** Сжать шаги в человекочитаемый отчёт (2-3 предложения на русском). */
    public String compressToSummary(AiModelConfig llmConfig, List<ScenarioStep> steps,
                                    String comment, String configSource, StepDescriber describer) {
        if (describer.isBdd()) {
            return compressBddSummary(llmConfig, steps, comment, configSource, describer);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("User's comment/goal: ").append(comment == null ? "—" : comment).append("\n");
        sb.append("Config source: ").append(configSource == null ? "—" : configSource).append("\n\n");
        sb.append("Key steps (failed first, then last 10 steps):\n");

        List<ScenarioStep> failed = steps.stream().filter(s -> "failed".equals(s.getStatus())).toList();
        for (ScenarioStep s : failed) {
            sb.append(formatStep(s, describer)).append("\n");
        }
        int total = steps.size();
        int from = Math.max(0, total - 10);
        for (int i = from; i < total; i++) {
            ScenarioStep s = steps.get(i);
            if ("failed".equals(s.getStatus())) continue;
            sb.append(formatStep(s, describer)).append("\n");
        }

        String prompt = """
                You are a QA engineer. Below is a short log of the last steps of a random monkey UI test.
                Identify the minimal sequence of 2-5 key steps that led to the failure
                (or describe what happened in 1-2 sentences if no failure).
                Discard clicks into empty space, scrolls, etc.
                Write in Russian, 1-3 sentences.
                Return ONLY raw JSON (no markdown fences):
                {"summary": "<short Russian text>"}

                %s
                """.formatted(sb.toString());
        try {
            String raw = chatService.chatJson(llmConfig, "Ты QA-инженер. Отвечай строго JSON.", prompt);
            JsonNode resp = objectMapper.readTree(stripFences(raw));
            String summary = resp.path("summary").asText("");
            log.info("Post-run LLM summary: {}", summary);
            return summary.isBlank() ? null : summary;
        } catch (Exception e) {
            log.warn("Post-run LLM summary failed: {}", e.getMessage());
            return null;
        }
    }

    private String compressBddSummary(AiModelConfig llmConfig, List<ScenarioStep> steps,
                                      String comment, String configSource, StepDescriber describer) {
        StringBuilder sb = new StringBuilder();
        sb.append("User's comment/goal: ").append(comment == null ? "—" : comment).append("\n");
        sb.append("Config source: ").append(configSource == null ? "—" : configSource).append("\n\n");
        sb.append("BDD scenario steps:\n");
        for (ScenarioStep s : steps) {
            sb.append(formatStep(s, describer)).append("\n");
        }

        String prompt = """
                You are a QA engineer analyzing a BDD test run.
                Identify the minimal failing step (if any) and explain the failure in Russian.
                Focus on the step's Gherkin line and what went wrong.
                Write 1-3 sentences.
                Return ONLY raw JSON (no markdown fences):
                {"summary": "<short Russian text>"}

                %s
                """.formatted(sb.toString());
        try {
            String raw = chatService.chatJson(llmConfig, "Ты QA-инженер. Отвечай строго JSON.", prompt);
            JsonNode resp = objectMapper.readTree(stripFences(raw));
            String summary = resp.path("summary").asText("");
            log.info("Post-run BDD LLM summary: {}", summary);
            return summary.isBlank() ? null : summary;
        } catch (Exception e) {
            log.warn("Post-run BDD LLM summary failed: {}", e.getMessage());
            return null;
        }
    }

    private String formatStep(ScenarioStep s, StepDescriber describer) {
        StringBuilder sb = new StringBuilder();
        sb.append(" - [").append(s.getStepNumber()).append("] ");

        String action = describer.action(s);
        String target = describer.target(s);
        if (action == null) action = "?";
        if (target == null) target = "—";

        sb.append("action=").append(action);
        sb.append(", target=").append(target);
        sb.append(", status=").append(s.getStatus());
        if (s.getErrors() != null && !s.getErrors().isEmpty()) {
            sb.append(", errors=").append(String.join("; ", s.getErrors()));
        }
        return sb.toString();
    }

    private String buildValidationPrompt(ScenarioStep step, StepDescriber describer) {
        String action = describer.action(step);
        String target = describer.target(step);
        if (action == null) action = "?";
        if (target == null) target = "—";
        String errors = step.getErrors() != null ? String.join("; ", step.getErrors()) : "—";

        if (describer.isBdd()) {
            return """
                    You are a UI testing expert. Below is a screenshot taken when a BDD test step FAILED.
                    BDD step: %s
                    Target (Gherkin line): %s
                    Errors: %s

                    Explain in 1-2 sentences in Russian what visual problem you see in the screenshot.
                    Also classify the failure cause into exactly one of:
                      - "UI_CHANGED" — element renamed/moved/removed, layout changed
                      - "WRONG_DATA" — invalid input data or wrong expected value
                      - "REAL_REGRESSION" — a real functional bug

                    Return ONLY raw JSON (no markdown fences):
                    {"reason": "...", "hypothesis": "UI_CHANGED|WRONG_DATA|REAL_REGRESSION"}
                    """.formatted(action, target, errors);
        }

        return """
                You are a UI testing expert. Below is a screenshot of a web page taken at the moment a test step FAILED.
                Step action: %s
                Target: %s
                Errors: %s
                Explain in 1-2 sentences in Russian what visual problem you see in the screenshot.
                If no visible problem, write "Визуальных проблем не обнаружено".
                Return ONLY raw JSON (no markdown fences):
                {"reason": "..."}
                """.formatted(action, target, errors);
    }

    private byte[] download(String url) {
        try {
            HttpClient client = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .GET()
                    .build();
            HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() / 100 == 2) {
                return response.body();
            }
            log.warn("Download {} failed: HTTP {}", url, response.statusCode());
            return null;
        } catch (Exception e) {
            log.warn("Failed to download screenshot: {}", e.getMessage());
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
