package com.webevaluator.core.repository;

import com.webevaluator.core.domain.RagReindexStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface RagReindexStatusRepository extends JpaRepository<RagReindexStatus, UUID> {
    Optional<RagReindexStatus> findByUser_Username(String username);
}