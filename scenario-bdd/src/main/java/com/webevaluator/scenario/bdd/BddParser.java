package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.webevaluator.scenario.bdd.ast.ExamplesAst;
import com.webevaluator.scenario.bdd.ast.FeatureAst;
import com.webevaluator.scenario.bdd.ast.ScenarioAst;
import com.webevaluator.scenario.bdd.ast.StepAst;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Component
@RequiredArgsConstructor
public class BddParser {

    private final BddStepRegistry registry;
    private final ObjectMapper objectMapper;
    private static final Pattern STEP_PATTERN = Pattern.compile("^(Given|When|Then|And|But)\\s+(.+)$");
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("<([^<>]+)>");

    public ParsedScenario parse(String text) {
        if (text == null || text.isBlank()) {
            return new ParsedScenario(Format.PLAIN, List.of());
        }
        Format format = detectFormat(text);
        if (format == Format.JSON) return parseJson(text);
        List<String> lines = extractLines(text, format);
        List<ParsedStep> steps = new ArrayList<>();
        for (String line : lines) steps.add(parseLine(line));
        return new ParsedScenario(format, steps);
    }

    /**
     * Полный Gherkin-AST: несколько Scenario, Background, Scenario Outline + Examples.
     * Существующий parse() не затрагивается — BDD работает как раньше.
     */
    public FeatureAst parseFeature(String text) {
        if (text == null || text.isBlank()) {
            return new FeatureAst(null, List.of(), List.of(), List.of("Пустой текст"));
        }

        List<String> lines = text.lines().toList();
        List<String> errors = new ArrayList<>();

        String featureName = null;
        List<StepAst> background = new ArrayList<>();
        List<ScenarioAst> scenarios = new ArrayList<>();

        ScenarioBuilder currentScenario = null;
        ExamplesBuilder currentExamples = null;
        boolean inBackground = false;
        boolean hasStartedContent = false;
        String lastStepKeyword = null;

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).trim();
            int lineNo = i + 1;

            if (line.isEmpty() || line.startsWith("#")) continue;

            // Flush pending Examples if not a table row
            if (currentExamples != null && !line.startsWith("|")) {
                if (currentScenario != null) {
                    currentScenario.examples.add(currentExamples.build());
                }
                currentExamples = null;
            }

            // Feature
            if (line.startsWith("Feature:")) {
                if (featureName != null) {
                    errors.add("Строка " + lineNo + ": повторный Feature");
                    continue;
                }
                featureName = line.substring("Feature:".length()).trim();
                continue;
            }

            // Background
            if (line.startsWith("Background:")) {
                if (currentScenario != null) {
                    scenarios.add(currentScenario.build());
                    currentScenario = null;
                }
                inBackground = true;
                hasStartedContent = true;
                lastStepKeyword = null;
                continue;
            }

            // Scenario Outline
            if (line.startsWith("Scenario Outline:")) {
                if (currentScenario != null) scenarios.add(currentScenario.build());
                currentScenario = new ScenarioBuilder(
                        line.substring("Scenario Outline:".length()).trim(), true);
                inBackground = false;
                hasStartedContent = true;
                lastStepKeyword = null;
                continue;
            }

            // Scenario
            if (line.startsWith("Scenario:")) {
                if (currentScenario != null) scenarios.add(currentScenario.build());
                currentScenario = new ScenarioBuilder(
                        line.substring("Scenario:".length()).trim(), false);
                inBackground = false;
                hasStartedContent = true;
                lastStepKeyword = null;
                continue;
            }

            // Examples:
            if (line.startsWith("Examples:")) {
                if (currentScenario == null || !currentScenario.outline) {
                    errors.add("Строка " + lineNo + ": Examples только для Scenario Outline");
                    continue;
                }
                currentExamples = new ExamplesBuilder();
                hasStartedContent = true;
                continue;
            }

            // Table row
            if (line.startsWith("|")) {
                if (currentExamples == null) {
                    errors.add("Строка " + lineNo + ": таблица вне Examples");
                    continue;
                }
                currentExamples.addRow(parseTableRow(line));
                continue;
            }

            // Step
            Matcher stepMatcher = STEP_PATTERN.matcher(line);
            if (stepMatcher.matches()) {
                String rawKw = stepMatcher.group(1);
                String stepText = stepMatcher.group(2).trim();
                String effective = rawKw;
                if (rawKw.equals("And") || rawKw.equals("But")) {
                    if (lastStepKeyword == null) {
                        errors.add("Строка " + lineNo + ": " + rawKw
                                + " без предыдущего Given/When/Then");
                    } else {
                        effective = lastStepKeyword;
                    }
                } else {
                    lastStepKeyword = rawKw;
                }
                StepAst step = new StepAst(effective, rawKw, stepText, lineNo);
                hasStartedContent = true;

                if (inBackground) {
                    background.add(step);
                } else if (currentScenario != null) {
                    currentScenario.steps.add(step);
                } else {
                    errors.add("Строка " + lineNo + ": шаг вне Background/Scenario");
                }
                continue;
            }

            // Unknown line
            if (hasStartedContent) {
                errors.add("Строка " + lineNo + ": нераспознанная строка: " + line);
            }
            // else: Feature description area — игнорируем
        }

        // Flush
        if (currentExamples != null && currentScenario != null) {
            currentScenario.examples.add(currentExamples.build());
        }
        if (currentScenario != null) scenarios.add(currentScenario.build());

        // Validation
        validateScenarios(scenarios, errors);
        if (!background.isEmpty() && scenarios.isEmpty()) {
            errors.add("Background без Scenario");
        }
        if (featureName == null && scenarios.isEmpty() && background.isEmpty()) {
            boolean hasText = lines.stream()
                    .anyMatch(l -> !l.trim().isEmpty() && !l.trim().startsWith("#"));
            if (hasText) errors.add("Не найдено ни Feature, ни Scenario, ни шагов");
        }

        return new FeatureAst(featureName, List.copyOf(background),
                List.copyOf(scenarios), List.copyOf(errors));
    }

    private List<String> parseTableRow(String line) {
        String inner = line;
        if (inner.startsWith("|")) inner = inner.substring(1);
        if (inner.endsWith("|")) inner = inner.substring(0, inner.length() - 1);
        List<String> cells = new ArrayList<>();
        for (String cell : inner.split("\\|", -1)) {
            cells.add(cell.trim());
        }
        return cells;
    }

    private void validateScenarios(List<ScenarioAst> scenarios, List<String> errors) {
        for (ScenarioAst sc : scenarios) {
            if (!sc.outline()) {
                if (!sc.examples().isEmpty()) {
                    errors.add("Scenario '" + sc.name() + "': Examples только для Scenario Outline");
                }
                continue;
            }
            Set<String> placeholders = new HashSet<>();
            for (StepAst step : sc.steps()) {
                Matcher m = PLACEHOLDER_PATTERN.matcher(step.text());
                while (m.find()) placeholders.add(m.group(1));
            }
            if (sc.examples().isEmpty()) {
                errors.add("Scenario Outline '" + sc.name() + "': нет Examples");
                continue;
            }
            for (ExamplesAst ex : sc.examples()) {
                if (ex.headers().isEmpty()) {
                    errors.add("Scenario Outline '" + sc.name() + "': Examples без заголовков");
                    continue;
                }
                Set<String> seen = new HashSet<>();
                Set<String> dup = new HashSet<>();
                for (String h : ex.headers()) {
                    if (!seen.add(h)) dup.add(h);
                }
                if (!dup.isEmpty()) {
                    errors.add("Scenario Outline '" + sc.name() + "': дубликаты колонок: " + dup);
                }
                Set<String> missing = new HashSet<>(placeholders);
                missing.removeAll(ex.headers());
                if (!missing.isEmpty()) {
                    errors.add("Scenario Outline '" + sc.name()
                            + "': placeholder'ы " + missing + " не покрыты Examples");
                }
                if (ex.rows().isEmpty()) {
                    errors.add("Scenario Outline '" + sc.name() + "': Examples без данных");
                }
            }
        }
    }

    private static class ScenarioBuilder {
        final String name;
        final boolean outline;
        final List<StepAst> steps = new ArrayList<>();
        final List<ExamplesAst> examples = new ArrayList<>();

        ScenarioBuilder(String name, boolean outline) {
            this.name = name;
            this.outline = outline;
        }

        ScenarioAst build() {
            return new ScenarioAst(name, outline,
                    List.copyOf(steps), List.copyOf(examples));
        }
    }

    private static class ExamplesBuilder {
        final List<String> headers = new ArrayList<>();
        final List<List<String>> rawRows = new ArrayList<>();

        void addRow(List<String> cells) {
            if (headers.isEmpty()) headers.addAll(cells);
            else rawRows.add(cells);
        }

        ExamplesAst build() {
            List<Map<String, String>> rows = new ArrayList<>();
            for (List<String> row : rawRows) {
                if (row.size() != headers.size()) continue;
                Map<String, String> map = new LinkedHashMap<>();
                for (int i = 0; i < headers.size(); i++) {
                    map.put(headers.get(i), row.get(i));
                }
                rows.add(map);
            }
            return new ExamplesAst(List.copyOf(headers), List.copyOf(rows));
        }
    }

    private Format detectFormat(String text) {
        String trimmed = text.trim();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) return Format.JSON;
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("Feature:") || line.startsWith("Scenario:")
                    || line.startsWith("Scenario Outline:") || line.startsWith("Background:")) {
                return Format.GHERKIN;
            }
            if (line.startsWith("Given ") || line.startsWith("When ")
                    || line.startsWith("Then ") || line.startsWith("And ")
                    || line.startsWith("But ")) {
                return Format.GHERKIN;
            }
        }
        return Format.PLAIN;
    }

    private List<String> extractLines(String text, Format format) {
        List<String> out = new ArrayList<>();
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (format == Format.GHERKIN) {
                if (line.startsWith("Feature:") || line.startsWith("Scenario:")
                        || line.startsWith("Scenario Outline:") || line.startsWith("Background:")) {
                    continue;
                }
                line = stripGherkinKeyword(line);
            } else {
                if (line.startsWith("#")) continue;
            }
            if (!line.isEmpty()) out.add(line);
        }
        return out;
    }

    private String stripGherkinKeyword(String line) {
        for (String kw : new String[]{"Given ", "When ", "Then ", "And ", "But "}) {
            if (line.startsWith(kw)) return line.substring(kw.length()).trim();
        }
        return line;
    }

    private ParsedStep parseLine(String line) {
        String lower = line.toLowerCase();
        for (BddStepRegistry.KeywordEntry entry : registry.getSortedKeywords()) {
            if (lower.startsWith(entry.keyword.toLowerCase())) {
                String rest = line.substring(entry.keyword.length()).trim();
                return parseArgs(entry.definition, line, rest);
            }
        }
        return new ParsedStep(line, false, null, null, "Команда не распознана");
    }

    private ParsedStep parseArgs(BddStepDefinition def, String originalLine, String rest) {
        Map<String, String> args = new LinkedHashMap<>();
        try {
            for (int i = 0; i < def.getArgs().size(); i++) {
                BddStepDefinition.ArgDefinition argDef = def.getArgs().get(i);
                if (argDef.prefix != null && !argDef.prefix.isBlank()) {
                    String prefix = " " + argDef.prefix.trim() + " ";
                    String padded = " " + rest + " ";
                    int idx = padded.indexOf(prefix);
                    if (idx < 0) {
                        return new ParsedStep(originalLine, false, def.getAction(), null,
                                "Ожидалось '" + argDef.prefix + "'");
                    }
                    rest = padded.substring(idx + prefix.length()).trim();
                }
                ArgValue av = extractArg(argDef, rest);
                if (av == null) {
                    return new ParsedStep(originalLine, false, def.getAction(), null,
                            "Не удалось разобрать аргумент '" + argDef.name + "'");
                }
                args.put(argDef.name, av.value);
                rest = av.rest;
            }
            if (def.getSuffix() != null && !def.getSuffix().isBlank()) {
                String suffix = def.getSuffix().trim();
                if (rest.equalsIgnoreCase(suffix)) {
                    rest = "";
                } else if (rest.toLowerCase().endsWith(" " + suffix.toLowerCase())) {
                    rest = rest.substring(0, rest.length() - suffix.length() - 1).trim();
                }
            }
            if (!rest.isBlank()) {
                return new ParsedStep(originalLine, false, def.getAction(), null,
                        "Лишние символы в конце: '" + rest + "'");
            }
            return new ParsedStep(originalLine, true, def.getAction(), args, null);
        } catch (Exception e) {
            return new ParsedStep(originalLine, false, def.getAction(), null, e.getMessage());
        }
    }

    private ArgValue extractArg(BddStepDefinition.ArgDefinition argDef, String rest) {
        String type = argDef.type;
        String value, remaining;

        if ("url".equals(type)) {
            value = rest.trim();
            if (!value.startsWith("https://")) return null;
            remaining = "";
        } else if ("text".equals(type) || "value".equals(type)) {
            if (rest.startsWith("\"")) {
                int end = rest.indexOf('"', 1);
                if (end < 0) return null;
                value = rest.substring(1, end);
                remaining = rest.substring(end + 1).trim();
            } else {
                int sp = rest.indexOf(' ');
                if (sp < 0) {
                    value = rest.trim();
                    remaining = "";
                } else {
                    value = rest.substring(0, sp);
                    remaining = rest.substring(sp + 1).trim();
                }
            }
        } else if ("expected".equals(type)) {
            if (rest.startsWith("\"")) {
                int end = rest.indexOf('"', 1);
                if (end < 0) return null;
                value = rest.substring(1, end);
                remaining = rest.substring(end + 1).trim();
            } else {
                value = rest.trim();
                remaining = "";
            }
        } else if ("target".equals(type)) {
            if (rest.startsWith("\"")) {
                int end = rest.indexOf('"', 1);
                if (end < 0) return null;
                String textVal = rest.substring(1, end);
                remaining = rest.substring(end + 1).trim();
                if (remaining.startsWith("(")) {
                    int pe = remaining.indexOf(')');
                    if (pe < 0) return null;
                    value = remaining.substring(1, pe);
                    remaining = remaining.substring(pe + 1).trim();
                } else {
                    value = "text=" + textVal;
                }
            } else if (rest.startsWith("(")) {
                int pe = rest.indexOf(')');
                if (pe < 0) return null;
                value = rest.substring(1, pe);
                remaining = rest.substring(pe + 1).trim();
            } else {
                int sp = rest.indexOf(' ');
                if (sp < 0) {
                    value = rest.trim();
                    remaining = "";
                } else {
                    value = rest.substring(0, sp);
                    remaining = rest.substring(sp + 1).trim();
                }
            }
        } else if ("selector".equals(type)) {
            if (rest.startsWith("\"")) {
                int end = rest.indexOf('"', 1);
                if (end < 0) return null;
                value = rest.substring(1, end);
                remaining = rest.substring(end + 1).trim();
            } else if (rest.startsWith("(")) {
                int pe = rest.indexOf(')');
                if (pe < 0) return null;
                value = rest.substring(1, pe);
                remaining = rest.substring(pe + 1).trim();
            } else {
                int sp = rest.indexOf(' ');
                if (sp < 0) {
                    value = rest.trim();
                    remaining = "";
                } else {
                    value = rest.substring(0, sp);
                    remaining = rest.substring(sp + 1).trim();
                }
            }
        } else if ("number".equals(type)) {
            int sp = rest.indexOf(' ');
            String tok = (sp < 0) ? rest.trim() : rest.substring(0, sp);
            try {
                Integer.parseInt(tok);
            } catch (Exception e) {
                return null;
            }
            value = tok;
            remaining = (sp < 0) ? "" : rest.substring(sp + 1).trim();
        } else if ("key".equals(type) || "word".equals(type) || "state".equals(type)) {
            int sp = rest.indexOf(' ');
            value = (sp < 0) ? rest.trim() : rest.substring(0, sp);
            remaining = (sp < 0) ? "" : rest.substring(sp + 1).trim();
        } else {
            return null;
        }
        if (value == null || value.isBlank()) return null;
        return new ArgValue(value, remaining);
    }

    private ParsedScenario parseJson(String text) {
        try {
            JsonNode root = objectMapper.readTree(text);
            JsonNode stepsNode = root.isArray() ? root : root.path("steps");
            if (!stepsNode.isArray()) {
                return new ParsedScenario(Format.JSON, List.of(
                        new ParsedStep(text, false, null, null,
                                "Ожидался массив шагов или поле 'steps'")));
            }
            List<ParsedStep> steps = new ArrayList<>();
            for (JsonNode s : stepsNode) {
                if (s.isTextual()) {
                    steps.add(parseLine(s.asText()));
                } else if (s.isObject()) {
                    steps.add(parseJsonStep(s));
                } else {
                    steps.add(new ParsedStep(s.toString(), false, null, null,
                            "Ожидалась строка или объект"));
                }
            }
            return new ParsedScenario(Format.JSON, steps);
        } catch (Exception e) {
            return new ParsedScenario(Format.JSON, List.of(
                    new ParsedStep("?", false, null, null,
                            "Некорректный JSON: " + e.getMessage())));
        }
    }

    private ParsedStep parseJsonStep(JsonNode node) {
        String action = node.path("action").asText(null);
        if (action == null || action.isBlank()) {
            return new ParsedStep(node.toString(), false, null, null, "Не указан 'action'");
        }
        BddStepDefinition def = registry.findByAction(action);
        if (def == null) {
            return new ParsedStep(node.toString(), false, action, null,
                    "Неизвестное действие: " + action);
        }
        Map<String, String> args = new LinkedHashMap<>();
        for (BddStepDefinition.ArgDefinition argDef : def.getArgs()) {
            JsonNode argNode = node.path(argDef.name);
            if (argNode.isMissingNode() || argNode.isNull()) {
                return new ParsedStep(node.toString(), false, action, null,
                        "Отсутствует аргумент '" + argDef.name + "'");
            }
            String val = argNode.asText();
            if ("number".equals(argDef.type)) {
                try {
                    Integer.parseInt(val);
                } catch (Exception e) {
                    return new ParsedStep(node.toString(), false, action, null,
                            "Аргумент '" + argDef.name + "' должен быть числом");
                }
            }
            args.put(argDef.name, val);
        }
        return new ParsedStep(node.toString(), true, action, args, null);
    }

    private record ArgValue(String value, String rest) {
    }

    public record ParsedScenario(Format format, List<ParsedStep> steps) {
    }

    public record ParsedStep(String line, boolean recognized, String action,
                             Map<String, String> args, String reason) {
    }

    public enum Format {PLAIN, GHERKIN, JSON}
}