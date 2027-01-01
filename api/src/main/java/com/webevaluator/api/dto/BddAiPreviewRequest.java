package com.webevaluator.api.dto;

import lombok.Data;

@Data
public class BddAiPreviewRequest {
    private String gherkinText;
    private String stepsText; // fallback
}