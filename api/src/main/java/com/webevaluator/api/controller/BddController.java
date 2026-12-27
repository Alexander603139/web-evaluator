package com.webevaluator.api.controller;

import com.webevaluator.scenario.bdd.BddStepDefinition;
import com.webevaluator.scenario.bdd.BddStepRegistry;
import com.webevaluator.scenario.bdd.BddValidationResult;
import com.webevaluator.scenario.bdd.BddValidationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/bdd")
@RequiredArgsConstructor
public class BddController {

    private final BddValidationService validationService;
    private final BddStepRegistry stepRegistry;

    @PostMapping("/validate")
    public ResponseEntity<BddValidationResult> validate(@RequestBody ValidateRequest request) {
        return ResponseEntity.ok(validationService.validate(request.stepsText()));
    }

    @GetMapping("/steps")
    public ResponseEntity<List<BddStepDefinition>> steps() {
        return ResponseEntity.ok(stepRegistry.getDefinitions());
    }

    public record ValidateRequest(String stepsText) {}
}
