package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.uiactions.PlaywrightActions;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Objects;

@Slf4j
@Component
@RequiredArgsConstructor
public class BddPlanExecutor {

    private final ObjectMapper objectMapper;

    public ExecResult execute(String planJson, PlaywrightActions pw) {
        try {
            JsonNode root = objectMapper.readTree(planJson);
            JsonNode actions = root.path("actions");
            if (!actions.isArray() || actions.isEmpty()) {
                throw new IllegalStateException("Пустой JSON-план");
            }
            for (JsonNode a : actions) {
                ExecResult res = executeAction(a, pw);
                if (res != null) return res;
            }
            return null;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Ошибка исполнения JSON-плана: " + e.getMessage(), e);
        }
    }

    public record ExecResult(String expected, String actual) {}

    private ExecResult executeAction(JsonNode a, PlaywrightActions pw) {
        String type = a.path("type").asText("");
        switch (type) {
            case "click" -> pw.click(a.path("selector").asText());
            case "navigate" -> pw.navigate(a.path("url").asText());
            case "doubleClick" -> pw.doubleClick(a.path("selector").asText());
            case "hover" -> pw.hover(a.path("selector").asText());
            case "type" -> pw.fill(a.path("selector").asText(), a.path("text").asText());
            case "pressKey" -> pw.pressKey(a.path("selector").asText(), a.path("key").asText());
            case "pressEnter" -> pw.pressEnter();
            case "selectOption" -> pw.selectOption(a.path("selector").asText(), a.path("value").asText());
            case "check" -> pw.check(a.path("selector").asText());
            case "uncheck" -> pw.uncheck(a.path("selector").asText());
            case "dragAndDrop" -> pw.dragAndDrop(a.path("source").asText(), a.path("target").asText());
            case "scroll" -> pw.scroll(a.path("dx").asInt(0), a.path("dy").asInt(0));
            case "goBack" -> pw.goBack();
            case "reload" -> pw.reload();
            case "waitForLoadState" -> pw.waitForLoadState(a.path("state").asText("domcontentloaded"));
            case "wait" -> pw.waitForTimeout(a.path("ms").asInt(500));
            case "expect" -> {
                String cond = a.path("condition").asText("visible");
                switch (cond) {
                    case "visible" -> {
                        String sel = a.path("selector").asText();
                        pw.waitForVisible(sel);
                        return new ExecResult("виден", "виден");
                    }
                    case "text" -> {
                        String sel = a.path("selector").asText();
                        String expected = a.path("expected").asText();
                        String actual = Objects.toString(pw.textContent(sel), "").trim();
                        return new ExecResult(expected, actual);
                    }
                    case "url" -> {
                        String expected = a.path("expected").asText();
                        String actual = Objects.toString(pw.getCurrentUrl(), "").trim();
                        return new ExecResult(expected, actual);
                    }
                    case "urlContains" -> {
                        String expected = a.path("expected").asText();
                        String actual = Objects.toString(pw.getCurrentUrl(), "").trim();
                        String pass = actual.contains(expected) ? expected : actual;
                        return new ExecResult(expected, pass);
                    }
                    default -> throw new IllegalStateException("Неизвестное условие expect: " + cond);
                }
            }
            default -> throw new IllegalStateException("Неизвестный тип действия плана: " + type);
        }
        return null;
    }
}