package com.webevaluator.orchestrator.service;

import com.webevaluator.core.domain.Job;
import com.webevaluator.core.domain.JobStatus;
import com.webevaluator.core.domain.ScenarioType;
import com.webevaluator.core.domain.User; // Импорт User
import com.webevaluator.orchestrator.repository.JobRepository;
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

    @Transactional
    public Job createJob(String url, ScenarioType scenarioType, String scenarioConfig, Credential credential, User user) {
        String finalConfig = scenarioConfig != null ? scenarioConfig : "{}";
        Long seed = null;

        try {
            JsonNode rootNode = objectMapper.readTree(finalConfig);
            if (rootNode.has("seed") && !rootNode.get("seed").isNull()) {
                seed = rootNode.get("seed").asLong();

                // МАГИЯ SEED: Если в конфиге ТОЛЬКО seed (или мало полей)
                if (rootNode.size() <= 2) { // например, seed и что-то еще
                    Optional<Job> originalJobOpt = jobRepository.findFirstBySeedOrderByCreatedAtDesc(seed);
                    if (originalJobOpt.isPresent()) {
                        // Берем конфиг из старой задачи
                        finalConfig = originalJobOpt.get().getRequestParams();
                        log.info("Seed magic: restored config from job {}", originalJobOpt.get().getId());
                    } else {
                        throw new IllegalArgumentException("Задача с таким seed не найдена. Невозможно восстановить параметры.");
                    }
                }
            }
        } catch (IllegalArgumentException e) {
            throw e; // <--- ПРОБРАСЫВАЕМ ОШИБКУ НАВЕРХ, чтобы фронтенд показал её
        } catch (Exception e) {
            log.warn("Could not parse config for seed extraction: {}", e.getMessage());
        }

        Job job = Job.builder()
                .targetUrl(url)
                .scenarioType(scenarioType)
                .status(JobStatus.PENDING)
                .requestParams(finalConfig)
                .credential(credential)
                .user(user)
                .seed(seed) // Сохраняем seed в колонку
                .build();

        Job saved = jobRepository.save(job);
        log.info("Created job {} with status PENDING for user {}", saved.getId(), user.getUsername());
        return saved;
    }

    @Transactional
    public void toggleSavedJob(UUID jobId) {
        Optional<SavedJob> existing = savedJobRepository.findByJobId(jobId);
        if (existing.isPresent()) {
            savedJobRepository.delete(existing.get());
        } else {
            Job job = jobRepository.findById(jobId).orElseThrow(() -> new RuntimeException("Job not found"));
            savedJobRepository.save(SavedJob.builder().job(job).build());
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
        savedJobRepository.deleteByJobId(jobId);
        jobRepository.deleteById(jobId);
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