package com.webevaluator.api.controller;

import com.webevaluator.scenario.bdd.BddValidationResult;
import com.webevaluator.scenario.bdd.BddValidationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/bdd")
@RequiredArgsConstructor
public class BddController {

    private final BddValidationService validationService;

    @PostMapping("/validate")
    public ResponseEntity<BddValidationResult> validate(@RequestBody ValidateRequest request) {
        return ResponseEntity.ok(validationService.validate(request.stepsText()));
    }

    public record ValidateRequest(String stepsText) {}
}
