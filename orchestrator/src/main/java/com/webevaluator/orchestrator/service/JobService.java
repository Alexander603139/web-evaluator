package com.webevaluator.orchestrator.service;

import com.webevaluator.core.domain.Job;
import com.webevaluator.core.domain.JobStatus;
import com.webevaluator.core.domain.ScenarioType;
import com.webevaluator.core.domain.User; // Импорт User
import com.webevaluator.orchestrator.repository.JobRepository;
import com.webevaluator.reporting.service.ArtifactStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.webevaluator.credentials.Credential;
import com.webevaluator.core.domain.SavedJob;
import com.webevaluator.core.repository.SavedJobRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class JobService {

    private final JobRepository jobRepository;

    private final SavedJobRepository savedJobRepository;
    private final ObjectMapper objectMapper;
    private final RagIndexService ragIndexService;
    private final ArtifactStorageService artifactStorageService;
    private final SeedRunResolver seedRunResolver;

    public boolean isSeedRun(String scenarioConfig) {
        if (scenarioConfig == null || scenarioConfig.isBlank()) return false;
        try {
            JsonNode node = objectMapper.readTree(scenarioConfig);
            return node.isObject() && node.has("seed") && !node.get("seed").isNull();
        } catch (Exception e) {
            return false;
        }
    }

    @Transactional
    public Job createJob(String url, ScenarioType scenarioType, String scenarioConfig,
                         Credential credential, User user, String comment) {
        String finalConfig = scenarioConfig != null ? scenarioConfig : "{}";
        String targetUrl = url;
        Long seed = null;

        JsonNode parsed = null;
        try {
            parsed = objectMapper.readTree(finalConfig);
        } catch (Exception e) {
            parsed = null;
        }

        if (parsed != null && parsed.isObject() && parsed.has("seed") && !parsed.get("seed").isNull()) {
            Long requestedSeed = seedRunResolver.parseSeed(parsed);
            Job source = seedRunResolver.resolveSource(requestedSeed, scenarioType, user);
            seedRunResolver.validateSource(source, user, scenarioType);
            finalConfig = seedRunResolver.buildConfig(source, requestedSeed);
            targetUrl = source.getTargetUrl();
            seed = requestedSeed;
            log.info("Seed run: restored params from job {}", source.getId());
        } else if (parsed == null) {
            // Config не JSON. Для BDD допускаем plain text — оборачиваем в {"stepsText": "..."}.
            if (scenarioType == ScenarioType.BDD) {
                try {
                    ObjectNode wrapper = objectMapper.createObjectNode();
                    wrapper.put("stepsText", finalConfig);
                    finalConfig = objectMapper.writeValueAsString(wrapper);
                    log.info("BDD config wrapped into stepsText JSON ({} chars)", finalConfig.length());
                } catch (Exception ex) {
                    throw new IllegalArgumentException("Не удалось обернуть BDD-конфиг: " + ex.getMessage());
                }
            } else {
                throw new IllegalArgumentException(
                        "scenarioConfig должен быть валидным JSON для сценария " + scenarioType);
            }
        }

        Job job = Job.builder()
                .targetUrl(targetUrl)
                .scenarioType(scenarioType)
                .status(JobStatus.PENDING)
                .requestParams(finalConfig)
                .credential(credential)
                .user(user)
                .seed(seed)
                .comment(comment)
                .build();

        return jobRepository.save(job);
    }

    public void toggleSavedJob(UUID jobId) {
        Optional<SavedJob> existing = savedJobRepository.findByJob_Id(jobId);
        Job job = jobRepository.findById(jobId)
                .orElseThrow(() -> new RuntimeException("Job not found"));
        if (existing.isPresent()) {
            savedJobRepository.delete(existing.get());
            ragIndexService.deleteVector(job);
        } else {
            savedJobRepository.save(SavedJob.builder().job(job).build());
            ragIndexService.indexSavedJob(job);
        }
    }

    @Transactional
    public void updateJobComment(UUID jobId, String comment) {
        Job job = jobRepository.findById(jobId).orElseThrow(() -> new RuntimeException("Job not found"));
        job.setComment(comment);
        jobRepository.save(job);
    }

    @Transactional
    public void deleteJob(UUID jobId) {
        try {
            artifactStorageService.deleteArtifacts(jobId.toString());
        } catch (Exception e) {
            log.warn("Failed to delete artifacts for job {}: {}", jobId, e.getMessage());
        }
        Job job = jobRepository.findById(jobId).orElse(null);
        boolean wasSaved = savedJobRepository.findByJob_Id(jobId).isPresent();
        savedJobRepository.deleteByJob_Id(jobId);
        jobRepository.deleteById(jobId);
        if (wasSaved && job != null) {
            try {
                ragIndexService.deleteVector(job);
            } catch (Exception e) {
                log.warn("Failed to delete vector for job {}: {}", jobId, e.getMessage());
            }
        }
    }

    @Transactional(readOnly = true)
    public Optional<Job> getJob(UUID jobId, User currentUser) {
        Optional<Job> jobOpt = jobRepository.findById(jobId);
        if (jobOpt.isPresent()) {
            Job job = jobOpt.get();
            // Если это не админ и задача принадлежит другому юзеру — скрываем её (возвращаем 404)
            if (!"ADMIN".equals(currentUser.getRole().name()) &&
                    (job.getUser() == null || !job.getUser().getId().equals(currentUser.getId()))) {
                return Optional.empty();
            }
        }
        return jobOpt;
    }

    @Transactional(readOnly = true)
    public List<Job> listAll(User currentUser) {
        if ("ADMIN".equals(currentUser.getRole().name())) {
            return jobRepository.findAll(Sort.by(Sort.Direction.DESC, "createdAt"));
        } else {
            // Юзер видит только свои задачи
            return jobRepository.findByUserIdOrderByCreatedAtDesc(currentUser.getId());
        }
    }
}