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

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class JobService {

    private final JobRepository jobRepository;

    @Transactional
    public Job createJob(String url, ScenarioType scenarioType, String scenarioConfig, Credential credential, User user) {
        Job job = Job.builder()
                .targetUrl(url)
                .scenarioType(scenarioType)
                .status(JobStatus.PENDING)
                .requestParams(scenarioConfig != null ? scenarioConfig : "{}")
                .credential(credential)
                .user(user) // <--- ПРИВЯЗЫВАЕМ К ПОЛЬЗОВАТЕЛЮ
                .build();

        Job saved = jobRepository.save(job);
        log.info("Created job {} with status PENDING for user {}", saved.getId(), user.getUsername());
        return saved;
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