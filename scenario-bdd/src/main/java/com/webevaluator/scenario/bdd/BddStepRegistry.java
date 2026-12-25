package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Component
public class BddStepRegistry {

    private final List<BddStepDefinition> definitions;
    private final List<KeywordEntry> sortedKeywords;

    public BddStepRegistry(ObjectMapper objectMapper) {
        this.definitions = load(objectMapper);
        this.sortedKeywords = flattenAndSort(definitions);
        log.info("Loaded {} BDD step definitions ({} keywords)",
                definitions.size(), sortedKeywords.size());
    }

    private List<BddStepDefinition> load(ObjectMapper om) {
        try (InputStream is = getClass().getClassLoader()
                .getResourceAsStream("bdd-steps.json")) {
            if (is == null) {
                throw new IllegalStateException("bdd-steps.json not found on classpath");
            }
            BddStepsFile file = om.readValue(is, BddStepsFile.class);
            return file.steps != null ? file.steps : List.of();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load bdd-steps.json", e);
        }
    }

    private List<KeywordEntry> flattenAndSort(List<BddStepDefinition> defs) {
        List<KeywordEntry> out = new ArrayList<>();
        for (BddStepDefinition def : defs) {
            if (def.getKeywords() == null) continue;
            for (String kw : def.getKeywords()) {
                if (kw != null && !kw.isBlank()) {
                    out.add(new KeywordEntry(kw, def));
                }
            }
        }
        out.sort((a, b) -> Integer.compare(b.keyword.length(), a.keyword.length()));
        return out;
    }

    public List<BddStepDefinition> getDefinitions() { return definitions; }
    public List<KeywordEntry> getSortedKeywords() { return sortedKeywords; }

    public BddStepDefinition findByAction(String action) {
        if (action == null) return null;
        for (BddStepDefinition def : definitions) {
            if (action.equals(def.getAction())) return def;
        }
        return null;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BddStepsFile {
        public int version;
        public List<BddStepDefinition> steps;
    }

    public static class KeywordEntry {
        public final String keyword;
        public final BddStepDefinition definition;

        public KeywordEntry(String keyword, BddStepDefinition definition) {
            this.keyword = keyword;
            this.definition = definition;
        }
    }
}