package com.webevaluator.core.repository;

import com.webevaluator.core.domain.SavedJob;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.UUID;

public interface SavedJobRepository extends JpaRepository<SavedJob, UUID> {
    Optional<SavedJob> findByJobId(UUID jobId);
    void deleteByJobId(UUID jobId);
}