package com.webevaluator.core.repository;

import com.webevaluator.core.domain.UserActiveAiModel;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface UserActiveAiModelRepository extends JpaRepository<UserActiveAiModel, UUID> {
    Optional<UserActiveAiModel> findByUser_Username(String username);
    Optional<UserActiveAiModel> findByUser_Id(UUID userId);
}
