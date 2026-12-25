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

@Slf4j
@Component
@RequiredArgsConstructor
public class BddParser {

    private final BddStepRegistry registry;
    private final ObjectMapper objectMapper;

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
                if (sp < 0) { value = rest.trim(); remaining = ""; }
                else { value = rest.substring(0, sp); remaining = rest.substring(sp + 1).trim(); }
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
                if (sp < 0) { value = rest.trim(); remaining = ""; }
                else { value = rest.substring(0, sp); remaining = rest.substring(sp + 1).trim(); }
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
                if (sp < 0) { value = rest.trim(); remaining = ""; }
                else { value = rest.substring(0, sp); remaining = rest.substring(sp + 1).trim(); }
            }
        } else if ("number".equals(type)) {
            int sp = rest.indexOf(' ');
            String tok = (sp < 0) ? rest.trim() : rest.substring(0, sp);
            try { Integer.parseInt(tok); } catch (Exception e) { return null; }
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
                try { Integer.parseInt(val); } catch (Exception e) {
                    return new ParsedStep(node.toString(), false, action, null,
                            "Аргумент '" + argDef.name + "' должен быть числом");
                }
            }
            args.put(argDef.name, val);
        }
        return new ParsedStep(node.toString(), true, action, args, null);
    }

    private record ArgValue(String value, String rest) {}

    public record ParsedScenario(Format format, List<ParsedStep> steps) {}
    public record ParsedStep(String line, boolean recognized, String action,
                             Map<String, String> args, String reason) {}
    public enum Format { PLAIN, GHERKIN, JSON }
}