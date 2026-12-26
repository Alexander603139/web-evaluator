package com.webevaluator.orchestrator.repository;

import com.webevaluator.core.domain.Job;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface JobRepository extends JpaRepository<Job, UUID> {
    List<Job> findByUserIdOrderByCreatedAtDesc(UUID userId);

    List<Job> findByUserId(UUID userId); // если еще нет
    Optional<Job> findFirstBySeedOrderByCreatedAtDesc(Long seed); // Для поиска эталона по seed
    void deleteByUserId(UUID userId);

    @Query(value = "SELECT * FROM jobs WHERE status = 'PENDING' ORDER BY created_at ASC LIMIT 1 FOR UPDATE SKIP LOCKED", nativeQuery = true)
    Optional<Job> findFirstPendingWithLock();

    @Query("SELECT j FROM Job j WHERE j.finishedAt < :cutoff AND j.artifactsCleanedAt IS NULL " +
            "AND j.status IN (com.webevaluator.core.domain.JobStatus.SUCCESS, com.webevaluator.core.domain.JobStatus.FAILED, com.webevaluator.core.domain.JobStatus.CANCELLED) " +
            "AND NOT EXISTS (SELECT s.id FROM com.webevaluator.core.domain.SavedJob s WHERE s.job = j)")
    List<Job> findArtifactCleanupCandidates(@Param("cutoff") OffsetDateTime cutoff);
}