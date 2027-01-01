package com.webevaluator.api.controller;

import com.webevaluator.auth.repository.UserRepository; // Используем тот репозиторий из модуля auth
import com.webevaluator.core.domain.User;
import com.webevaluator.core.exception.SecurityPolicyViolationException;
import com.webevaluator.core.repository.RagReindexStatusRepository;
import com.webevaluator.core.security.UrlSecurityPolicy;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.api.dto.JobResponse;
import com.webevaluator.api.dto.RunRequest;
import com.webevaluator.api.dto.RunResponse;
import com.webevaluator.core.domain.Job;
import com.webevaluator.orchestrator.service.JobService;
import com.webevaluator.reporting.service.ArtifactStorageService;
import com.webevaluator.reporting.service.ReportService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import com.webevaluator.core.repository.SavedJobRepository;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

@Slf4j
@RestController
@RequestMapping("/api/v1/runs")
@RequiredArgsConstructor
public class RunController {

    private final JobService jobService;
    private final SavedJobRepository savedJobRepository;
    private final ReportService reportService;
    private final ObjectMapper objectMapper;
    private final UrlSecurityPolicy securityPolicy;
    private final UserRepository userRepository; // <--- ДОБАВИЛИ РЕПОЗИТОРИЙ
    private final RagReindexStatusRepository ragReindexStatusRepository;
    private final ArtifactStorageService artifactStorageService;

    private static final Pattern SCREENSHOT_FILE = Pattern.compile("^(step|audit|final)(_\\d+)?_screenshot\\.png$");
    // Вспомогательный метод для получения текущего пользователя
    private User getCurrentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            throw new RuntimeException("Unauthorized");
        }
        Object principal = auth.getPrincipal();
        if (principal instanceof User) {
            return (User) principal; // Для API-Key
        }
        // Для JWT (auth.getName() возвращает username)
        return userRepository.findByUsername(auth.getName())
                .orElseThrow(() -> new RuntimeException("User not found: " + auth.getName()));
    }

    @PostMapping
    public ResponseEntity<RunResponse> createRun(@Valid @RequestBody RunRequest request) {
        if (!jobService.isSeedRun(request.getScenarioConfig())) {
            if (request.getUrl() == null || request.getUrl().isBlank()) {
                throw new SecurityPolicyViolationException("URL is required");
            }
            securityPolicy.validate(request.getUrl());
        }

        User currentUser = getCurrentUser();

        ragReindexStatusRepository.findByUser_Username(currentUser.getUsername())
                .filter(s -> "RUNNING".equals(s.getStatus()))
                .ifPresent(s -> {
                    throw new org.springframework.web.server.ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Идёт переиндексация RAG. Запуск теста временно недоступен.");
                });
        if (request.getScenarioType() == com.webevaluator.core.domain.ScenarioType.MONKEY_AI) {
            boolean isAdmin = "ADMIN".equals(currentUser.getRole().name());
            boolean aiEnabled = Boolean.TRUE.equals(currentUser.getAiEnabled());
            if (!isAdmin && !aiEnabled) {
                throw new org.springframework.web.server.ResponseStatusException(
                        HttpStatus.FORBIDDEN, "AI-тестирование недоступно для вашей учетной записи");
            }
        }

        log.info("Received run request: url={}, scenarioType={}", request.getUrl(), request.getScenarioType());
        Job job = jobService.createJob(
                request.getUrl(),
                request.getScenarioType(),
                request.getScenarioConfig(),
                request.getCredential(),
                currentUser,
                request.getComment()); // <--- ПЕРЕДАЕМ ПОЛЬЗОВАТЕЛЯ

        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new RunResponse(job.getId(), job.getStatus()));
    }

    @GetMapping("/{jobId}")
    public ResponseEntity<JobResponse> getRun(@PathVariable("jobId") UUID jobId) {
        Optional<Job> jobOpt = jobService.getJob(jobId, getCurrentUser());
        if (jobOpt.isEmpty()) return ResponseEntity.notFound().build();

        Job job = jobOpt.get();
        boolean isSaved = savedJobRepository.findByJob_Id(job.getId()).isPresent();

        JobResponse.JobResponseBuilder builder = JobResponse.builder()
                .jobId(job.getId())
                .scenarioType(job.getScenarioType())
                .status(job.getStatus())
                .targetUrl(job.getTargetUrl())
                .createdAt(job.getCreatedAt())
                .startedAt(job.getStartedAt())
                .finishedAt(job.getFinishedAt())
                .error(job.getError())
                .requestParams(job.getRequestParams())
                .comment(job.getComment())
                .isSaved(isSaved)
                .seed(job.getSeed() != null ? job.getSeed().toString() : null);

        reportService.getReport(jobId).ifPresent(report -> {
            try {
                JobResponse.Summary summary = objectMapper.readValue(
                        report.getSummary(), JobResponse.Summary.class);

                // Явно прокидываем seed из базы, чтобы он точно был в отчете
                summary.setSeed(job.getSeed() != null ? job.getSeed().toString() : null);

                List<JobResponse.Step> steps = objectMapper.readValue(
                        report.getSteps(), new TypeReference<>() {});
                Map<String, Object> artifacts = objectMapper.readValue(
                        report.getArtifacts(), new TypeReference<Map<String, Object>>() {});
                builder.report(JobResponse.ReportData.builder()
                        .summary(summary).steps(steps).artifacts(artifacts).build());
            } catch (Exception e) {
                log.error("Failed to parse report for job {}", jobId, e);
            }
        });

        return ResponseEntity.ok(builder.build());
    }

    @GetMapping("/{jobId}/screenshots/{filename}")
    public ResponseEntity<Map<String, String>> getScreenshotUrl(@PathVariable UUID jobId, @PathVariable String filename) {
        if (!SCREENSHOT_FILE.matcher(filename).matches()) return ResponseEntity.badRequest().build();
        if (jobService.getJob(jobId, getCurrentUser()).isEmpty()) return ResponseEntity.notFound().build();
        if (!artifactStorageService.artifactExists(jobId.toString(), filename)) return ResponseEntity.notFound().build();
        String url = artifactStorageService.getPresignedUrl(jobId.toString(), filename);
        return ResponseEntity.ok(Map.of("url", url));
    }

    @GetMapping
    public ResponseEntity<List<JobResponse>> listRuns() {
        List<JobResponse> responses = jobService.listAll(getCurrentUser()).stream()
                .map(job -> {
                    // Проверяем, есть ли задача в избранном
                    boolean isSaved = savedJobRepository.findByJob_Id(job.getId()).isPresent();

                    return JobResponse.builder()
                            .jobId(job.getId())
                            .scenarioType(job.getScenarioType())
                            .status(job.getStatus())
                            .targetUrl(job.getTargetUrl())
                            .createdAt(job.getCreatedAt())
                            .startedAt(job.getStartedAt())
                            .finishedAt(job.getFinishedAt())
                            .error(job.getError())
                            .username(job.getUser() != null ? job.getUser().getUsername() : null)
                            .requestParams(job.getRequestParams()) // <--- ДОБАВИЛИ
                            .comment(job.getComment())             // <--- ДОБАВИЛИ
                            .isSaved(isSaved)                      // <--- ДОБАВИЛИ
                            .seed(job.getSeed() != null ? job.getSeed().toString() : null)
                            .build();
                })
                .toList();
        return ResponseEntity.ok(responses);
    }

    @PatchMapping("/{jobId}/comment")
    public ResponseEntity<Void> updateComment(@PathVariable UUID jobId, @RequestBody Map<String, String> body) {
        jobService.updateJobComment(jobId, body.get("comment"));
        return ResponseEntity.ok().build();
    }

    @PostMapping("/{jobId}/save")
    public ResponseEntity<Void> toggleSave(@PathVariable UUID jobId) {
        jobService.toggleSavedJob(jobId);
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/{jobId}")
    public ResponseEntity<Void> deleteRun(@PathVariable UUID jobId) {
        jobService.deleteJob(jobId);
        return ResponseEntity.noContent().build();
    }
}