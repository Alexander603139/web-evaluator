package com.webevaluator.api.dto;

import com.webevaluator.core.domain.ScenarioType;
import jakarta.validation.constraints.NotNull;
import com.webevaluator.credentials.Credential;
import lombok.Data;

@Data
public class RunRequest {
    private String url;

    @NotNull(message = "scenarioType is required")
    private ScenarioType scenarioType;

    private String scenarioConfig;
    private Credential credential;
    private String comment;
}