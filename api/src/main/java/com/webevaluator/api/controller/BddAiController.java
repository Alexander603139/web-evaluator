package com.webevaluator.api.controller;

import com.webevaluator.api.dto.BddAiPreviewRequest;
import com.webevaluator.api.dto.BddAiPreviewResponse;
import com.webevaluator.scenario.bdd.BddAiPreviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/bdd-ai")
@RequiredArgsConstructor
public class BddAiController {

    private final BddAiPreviewService previewService;

    @PostMapping("/preview")
    public ResponseEntity<BddAiPreviewResponse> preview(@RequestBody BddAiPreviewRequest request) {
        String text = request.getGherkinText() != null && !request.getGherkinText().isBlank()
                ? request.getGherkinText()
                : request.getStepsText();

        BddAiPreviewService.PreviewResult res = previewService.preview(text);

        BddAiPreviewResponse response = BddAiPreviewResponse.builder()
                .valid(res.valid())
                .errors(res.errors())
                .steps(res.steps().stream()
                        .map(p -> BddAiPreviewResponse.Step.builder()
                                .gherkinLine(p.gherkinLine())
                                .scenarioName(p.scenarioName())
                                .scenarioIndex(p.scenarioIndex())
                                .featureName(p.featureName())
                                .mappingStatus(p.mappingStatus())
                                .action(p.action())
                                .plannedLocator(p.plannedLocator())
                                .build())
                        .toList())
                .build();

        return ResponseEntity.ok(response);
    }
}