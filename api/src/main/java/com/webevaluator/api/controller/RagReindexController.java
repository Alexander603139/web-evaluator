package com.webevaluator.api.controller;

import com.webevaluator.orchestrator.service.RagReindexService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/rag")
@RequiredArgsConstructor
public class RagReindexController {

    private final RagReindexService ragReindexService;

    @PostMapping("/reindex")
    public ResponseEntity<?> startReindex(Authentication authentication) {
        var r = ragReindexService.start(authentication.getName());
        if (!r.started()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", r.message() != null ? r.message() : "Already running"));
        }
        return ResponseEntity.accepted().body(Map.of("status", "RUNNING"));
    }

    @GetMapping("/reindex/status")
    public ResponseEntity<?> getStatus(Authentication authentication) {
        var s = ragReindexService.getStatus(authentication.getName());
        if (s == null) return ResponseEntity.ok(Map.of("status", "IDLE"));
        return ResponseEntity.ok(s);
    }
}
