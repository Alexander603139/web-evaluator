package com.webevaluator.core.repository;

import com.webevaluator.core.domain.AiModel;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AiModelRepository extends JpaRepository<AiModel, UUID> {
    List<AiModel> findByOwner_UsernameOrderByCreatedAtAsc(String username);
    Optional<AiModel> findByIdAndOwner_Username(UUID id, String username);
    boolean existsByOwner_UsernameAndSlug(String username, String slug);
}
