package com.webevaluator.core.scenario;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class ScenarioResult {
    private int totalSteps;
    private int errorCount;
    private boolean goalAchieved;
    private Long seed;
    private List<ScenarioStep> steps;

    private String pageSignature;               // <--- новое (JSON страницы)
    private String configSource;                // <--- новое (SEED_RUN|AI_WITH_RAG|AI_ZERO_SHOT|RAG_DIRECT_MATCH|DEFAULT_SAFE)
    private List<String> ragReferenceJobIds;    // <--- новое (id RAG-примеров)
    private String effectiveConfig;             // <--- новое (JSON эффективного конфига + reasonin
    private String aiSummary;
    private String finalScreenshotUrl;
}