package com.webevaluator.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.webevaluator.core.domain.JobStatus;
import com.webevaluator.core.domain.ScenarioType;
import lombok.Builder;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Data
@Builder
public class JobResponse {
    private UUID jobId;
    private ScenarioType scenarioType;
    private JobStatus status;
    private String targetUrl;
    private OffsetDateTime createdAt;
    private OffsetDateTime startedAt;
    private OffsetDateTime finishedAt;
    private String error;
    private ReportData report;
    private String username;
    private String requestParams; // JSON-конфиг
    private String comment;
    private boolean isSaved;
    private String seed;
    private String screenshotUrl;

    @Data
    @Builder
    public static class ReportData {
        private Summary summary;
        private List<Step> steps;
        private Map<String, Object> artifacts;
    }

    @Data
    @Builder
    public static class Summary {
        private int totalSteps;
        private int errorCount;
        private boolean goalAchieved;
        private String seed;
        private String configUsed; // Для отображения "оригинального" конфига
        private String pageSignature;             // <--- новое
        private String configSource;              // <--- новое
        private List<String> ragReferenceJobIds;  // <--- новое
        private String effectiveConfig;           // <--- новое
        private String aiSummary;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private String finalScreenshotUrl;
    }

    @Data
    @Builder
    public static class Step {
        private int stepNumber;
        private String action;
        private String target;
        private String status;
        private OffsetDateTime timestamp;
        private List<String> errors;
        private String inputValue;
        private String screenshotFile;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private String gherkinLine;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private String expected;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private String actual;

        // BDD-AI: иерархия
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private String featureName;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private String scenarioName;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private Integer scenarioIndex;
    }
}