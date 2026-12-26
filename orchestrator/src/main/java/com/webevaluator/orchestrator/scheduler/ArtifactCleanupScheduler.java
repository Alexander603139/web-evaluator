package com.webevaluator.orchestrator.scheduler;

import com.webevaluator.core.domain.Job;
import com.webevaluator.orchestrator.repository.JobRepository;
import com.webevaluator.reporting.service.ArtifactStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class ArtifactCleanupScheduler {

    private final JobRepository jobRepository;
    private final ArtifactStorageService artifactStorageService;

    @Value("${app.artifacts.retention-days:30}")
    private int retentionDays;

    @Scheduled(cron = "${app.artifacts.cleanup-cron:0 0 3 * * *}")
    public void cleanupOldArtifacts() {
        OffsetDateTime cutoff = OffsetDateTime.now().minusDays(retentionDays);
        List<Job> candidates = jobRepository.findArtifactCleanupCandidates(cutoff);
        if (candidates.isEmpty()) return;

        int cleaned = 0;
        for (Job job : candidates) {
            try {
                artifactStorageService.deleteArtifacts(job.getId().toString());
                job.setArtifactsCleanedAt(OffsetDateTime.now());
                jobRepository.save(job);
                cleaned++;
            } catch (Exception e) {
                log.warn("Artifact cleanup failed for job {}: {}", job.getId(), e.getMessage());
            }
        }
        log.info("Artifact cleanup: {} of {} jobs cleaned (retention {} days)", cleaned, candidates.size(), retentionDays);
    }
}
