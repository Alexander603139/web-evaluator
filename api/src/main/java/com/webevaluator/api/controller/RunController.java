package com.webevaluator.api.controller;

import com.webevaluator.auth.repository.UserRepository; // Используем тот репозиторий из модуля auth
import com.webevaluator.core.domain.User;
import com.webevaluator.core.security.UrlSecurityPolicy;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.api.dto.JobResponse;
import com.webevaluator.api.dto.RunRequest;
import com.webevaluator.api.dto.RunResponse;
import com.webevaluator.core.domain.Job;
import com.webevaluator.orchestrator.service.JobService;
import com.webevaluator.reporting.service.ReportService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/api/v1/runs")
@RequiredArgsConstructor
public class RunController {

    private final JobService jobService;
    private final ReportService reportService;
    private final ObjectMapper objectMapper;
    private final UrlSecurityPolicy securityPolicy;
    private final UserRepository userRepository; // <--- ДОБАВИЛИ РЕПОЗИТОРИЙ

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
        securityPolicy.validate(request.getUrl());

        log.info("Received run request: url={}, scenarioType={}", request.getUrl(), request.getScenarioType());
        Job job = jobService.createJob(
                request.getUrl(),
                request.getScenarioType(),
                request.getScenarioConfig(),
                request.getCredential(),
                getCurrentUser()); // <--- ПЕРЕДАЕМ ПОЛЬЗОВАТЕЛЯ

        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new RunResponse(job.getId(), job.getStatus()));
    }

    @GetMapping("/{jobId}")
    public ResponseEntity<JobResponse> getRun(@PathVariable("jobId") UUID jobId) {
        // <--- ПЕРЕДАЕМ ПОЛЬЗОВАТЕЛЯ В СЕРВИС
        Optional<Job> jobOpt = jobService.getJob(jobId, getCurrentUser());
        if (jobOpt.isEmpty()) return ResponseEntity.notFound().build();

        Job job = jobOpt.get();
        JobResponse.JobResponseBuilder builder = JobResponse.builder()
                .jobId(job.getId())
                .scenarioType(job.getScenarioType())
                .status(job.getStatus())
                .targetUrl(job.getTargetUrl())
                .createdAt(job.getCreatedAt())
                .startedAt(job.getStartedAt())
                .finishedAt(job.getFinishedAt())
                .error(job.getError());

        reportService.getReport(jobId).ifPresent(report -> {
            try {
                JobResponse.Summary summary = objectMapper.readValue(
                        report.getSummary(), JobResponse.Summary.class);
                List<JobResponse.Step> steps = objectMapper.readValue(
                        report.getSteps(), new TypeReference<>() {});
                builder.report(JobResponse.ReportData.builder()
                        .summary(summary).steps(steps).build());
            } catch (Exception e) {
                log.error("Failed to parse report for job {}", jobId, e);
            }
        });

        return ResponseEntity.ok(builder.build());
    }

    @GetMapping
    public ResponseEntity<List<JobResponse>> listRuns() {
        List<JobResponse> responses = jobService.listAll(getCurrentUser()).stream()
                .map(job -> {
                    // Создаем билдер и сразу заполняем его данными
                    JobResponse.JobResponseBuilder builder = JobResponse.builder()
                            .jobId(job.getId())
                            .scenarioType(job.getScenarioType())
                            .status(job.getStatus())
                            .targetUrl(job.getTargetUrl())
                            .createdAt(job.getCreatedAt())
                            .startedAt(job.getStartedAt())   // <--- ПЕРЕДАЕМ НАПРЯМУЮ
                            .finishedAt(job.getFinishedAt()) // <--- ПЕРЕДАЕМ НАПРЯМУЮ
                            .error(job.getError());

                    // Если у задачи есть пользователь, добавляем его имя
                    if (job.getUser() != null) {
                        builder.username(job.getUser().getUsername());
                    }

                    return builder.build();
                })
                .toList();
        return ResponseEntity.ok(responses);
    }
}