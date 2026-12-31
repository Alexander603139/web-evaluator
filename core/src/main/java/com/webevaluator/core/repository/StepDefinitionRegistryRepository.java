package com.webevaluator.core.repository;

import com.webevaluator.core.domain.StepDefinitionRegistryEntry;
import com.webevaluator.core.domain.StepType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface StepDefinitionRegistryRepository
        extends JpaRepository<StepDefinitionRegistryEntry, UUID> {

    Optional<StepDefinitionRegistryEntry>
    findFirstByNormalizedPhraseAndStepTypeAndUserIsNullOrderByCreatedAtDesc(
            String normalizedPhrase, StepType stepType);

    Optional<StepDefinitionRegistryEntry>
    findFirstByNormalizedPhraseAndStepTypeAndUser_IdOrderByCreatedAtDesc(
            String normalizedPhrase, StepType stepType, UUID userId);

    Optional<StepDefinitionRegistryEntry>
    findFirstByUser_IdAndNormalizedPhraseAndStepTypeAndPromptVersionAndModel_IdAndDefinitionVersionOrderByCreatedAtDesc(
            UUID userId, String normalizedPhrase, StepType stepType,
            String promptVersion, UUID modelId, Integer definitionVersion);
}
