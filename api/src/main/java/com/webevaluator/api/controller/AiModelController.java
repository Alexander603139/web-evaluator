package com.webevaluator.api.controller;

import com.webevaluator.ai.gateway.model.NewAiModel;
import com.webevaluator.ai.gateway.service.AiModelService;
import com.webevaluator.core.domain.AiModel;
import com.webevaluator.ai.gateway.service.EmbeddingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/ai-models")
@RequiredArgsConstructor
public class AiModelController {

    private final AiModelService aiModelService;
    private final EmbeddingService embeddingService;

    @GetMapping
    public ResponseEntity<List<AiModelResponse>> listModels(Authentication authentication) {
        return ResponseEntity.ok(aiModelService.listModels(authentication.getName()).stream()
                .map(AiModelResponse::from)
                .toList());
    }

    @PostMapping
    public ResponseEntity<?> addModel(@RequestBody AddModelRequest request, Authentication authentication) {
        try {
            AiModel model = aiModelService.addModel(authentication.getName(), new NewAiModel(
                    request.slug(),
                    request.name(),
                    request.baseUrl(),
                    request.modelName(),
                    request.dimension(),
                    request.requiresPrefix(),
                    request.apiKey()
            ));
            return ResponseEntity.status(HttpStatus.CREATED).body(AiModelResponse.from(model));
        } catch (IllegalArgumentException e) {
            return badRequest(e.getMessage());
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteModel(@PathVariable UUID id, Authentication authentication) {
        try {
            aiModelService.deleteModel(authentication.getName(), id);
            return ResponseEntity.noContent().build();
        } catch (IllegalArgumentException e) {
            return badRequest(e.getMessage());
        }
    }

    @GetMapping("/active")
    public ResponseEntity<AiModelResponse> getActiveModel(Authentication authentication) {
        return aiModelService.getActiveModel(authentication.getName())
                .map(model -> ResponseEntity.ok(AiModelResponse.from(model)))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PutMapping("/active")
    public ResponseEntity<?> setActiveModel(@RequestBody SetActiveModelRequest request, Authentication authentication) {
        try {
            AiModel model = aiModelService.setActiveModel(authentication.getName(), request.id());
            return ResponseEntity.ok(AiModelResponse.from(model));
        } catch (IllegalArgumentException e) {
            return badRequest(e.getMessage());
        }
    }

    private ResponseEntity<Map<String, String>> badRequest(String message) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("message", message));
    }

    public record SetActiveModelRequest(UUID id) {}

    public record AddModelRequest(
            String slug,
            String name,
            String baseUrl,
            String modelName,
            Integer dimension,
            boolean requiresPrefix,
            String apiKey
    ) {}

    public record AiModelResponse(
            UUID id,
            String slug,
            String name,
            String baseUrl,
            String modelName,
            Integer dimension,
            boolean requiresPrefix,
            boolean hasApiKey
    ) {
        static AiModelResponse from(AiModel model) {
            return new AiModelResponse(
                    model.getId(),
                    model.getSlug(),
                    model.getName(),
                    model.getBaseUrl(),
                    model.getModelName(),
                    model.getDimension(),
                    model.isRequiresPrefix(),
                    model.getApiKey() != null && !model.getApiKey().isBlank()
            );
        }
    }

    @PostMapping("/test")
    public ResponseEntity<?> testModel(@RequestBody TestModelRequest request) {
        try {
            int dimension = embeddingService.testConnection(
                    request.baseUrl(),
                    request.modelName(),
                    request.apiKey()
            );
            return ResponseEntity.ok(Map.of("dimension", dimension));
        } catch (Exception e) {
            return badRequest(e.getMessage());
        }
    }

    public record TestModelRequest(
            String baseUrl,
            String modelName,
            String apiKey
    ) {}
}
