package com.webevaluator.core.repository;

import com.webevaluator.core.domain.SavedJob;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SavedJobRepository extends JpaRepository<SavedJob, UUID> {
    Optional<SavedJob> findByJob_Id(UUID jobId);
    void deleteByJob_Id(UUID jobId);
    List<SavedJob> findByJob_User_Id(UUID userId);
}