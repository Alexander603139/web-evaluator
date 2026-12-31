package com.webevaluator.scenario.bdd;

import com.webevaluator.core.domain.AiModel;
import com.webevaluator.core.domain.DefinitionSource;
import com.webevaluator.core.domain.StepDefinitionRegistryEntry;
import com.webevaluator.core.domain.StepType;
import com.webevaluator.core.domain.User;
import com.webevaluator.core.repository.StepDefinitionRegistryRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class StepDefinitionRegistryService {

    private final StepDefinitionRegistryRepository repository;
    private final EntityManager em;

    /**
     * Поиск определения в кэше.
     * myOnly=false: сначала per-user (source=AI_GENERATED), потом глобальный (source=MANUAL).
     * myOnly=true:  только per-user. Глобальный MANUAL не используется.
     */
    @Transactional(readOnly = true)
    public Optional<StepDefinitionRegistryEntry> lookup(
            String phrase, StepType stepType, UUID userId, boolean myOnly) {

        String normalized = StepDefinitionNormalizer.normalize(phrase);
        if (normalized.isBlank()) return Optional.empty();

        if (userId != null) {
            var own = repository
                    .findFirstByNormalizedPhraseAndStepTypeAndUser_IdOrderByCreatedAtDesc(
                            normalized, stepType, userId);
            if (own.isPresent()) return own;
        }
        if (myOnly) return Optional.empty();
        return repository
                .findFirstByNormalizedPhraseAndStepTypeAndUserIsNullOrderByCreatedAtDesc(
                        normalized, stepType);
    }

    /**
     * Идемпотентная запись: если запись с тем же ключом есть — обновляет definitionRef/confidence,
     * иначе создаёт. Ключ определяется source:
     *   MANUAL       → (normalized_phrase, step_type), user_id = NULL
     *   AI_GENERATED → (user_id, phrase, type, prompt_version, model_id, definition_version)
     */
    @Transactional
    public StepDefinitionRegistryEntry save(
            UUID userId, String phrase, StepType stepType, DefinitionSource source,
            String definitionRef, BigDecimal confidence,
            String promptVersion, UUID modelId, Integer definitionVersion) {

        if (phrase == null || phrase.isBlank()) {
            throw new IllegalArgumentException("phrase is blank");
        }
        if (source == null) source = DefinitionSource.MANUAL;

        String normalized = StepDefinitionNormalizer.normalize(phrase);
        int defVer = definitionVersion != null ? definitionVersion : 1;
        BigDecimal conf = confidence != null ? confidence : BigDecimal.ONE;

        Optional<StepDefinitionRegistryEntry> existing;
        if (source == DefinitionSource.MANUAL && userId == null) {
            existing = repository
                    .findFirstByNormalizedPhraseAndStepTypeAndUserIsNullOrderByCreatedAtDesc(
                            normalized, stepType);
        } else if (source == DefinitionSource.AI_GENERATED && userId != null) {
            existing = repository
                    .findFirstByUser_IdAndNormalizedPhraseAndStepTypeAndPromptVersionAndModel_IdAndDefinitionVersionOrderByCreatedAtDesc(
                            userId, normalized, stepType, promptVersion, modelId, defVer);
        } else {
            existing = Optional.empty();
        }

        if (existing.isPresent()) {
            StepDefinitionRegistryEntry e = existing.get();
            e.setDefinitionRef(definitionRef);
            e.setConfidence(conf);
            return repository.save(e);
        }

        User userRef = userId == null ? null : em.getReference(User.class, userId);
        AiModel modelRef = modelId == null ? null : em.getReference(AiModel.class, modelId);

        StepDefinitionRegistryEntry entry = StepDefinitionRegistryEntry.builder()
                .user(userRef)
                .normalizedPhrase(normalized)
                .stepType(stepType)
                .source(source)
                .definitionRef(definitionRef)
                .confidence(conf)
                .promptVersion(promptVersion)
                .model(modelRef)
                .definitionVersion(defVer)
                .build();
        return repository.save(entry);
    }

    @Transactional
    public void touch(UUID id) {
        if (id == null) return;
        repository.findById(id).ifPresent(e -> {
            e.setLastUsedAt(OffsetDateTime.now());
            repository.save(e);
        });
    }
}