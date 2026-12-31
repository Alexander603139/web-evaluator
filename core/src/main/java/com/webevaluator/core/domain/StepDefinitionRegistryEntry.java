package com.webevaluator.core.domain;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "step_definitions_registry")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class StepDefinitionRegistryEntry {

    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne
    @JoinColumn(name = "user_id")
    private User user;

    @Column(name = "normalized_phrase", nullable = false, columnDefinition = "TEXT")
    private String normalizedPhrase;

    @Enumerated(EnumType.STRING)
    @Column(name = "step_type", nullable = false, length = 16)
    private StepType stepType;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 16)
    private DefinitionSource source;

    @Column(name = "definition_ref", nullable = false, columnDefinition = "TEXT")
    private String definitionRef;

    @Column(nullable = false, precision = 4, scale = 3)
    private BigDecimal confidence;

    @Column(name = "prompt_version", length = 64)
    private String promptVersion;

    @ManyToOne
    @JoinColumn(name = "model_id")
    private AiModel model;

    @Column(name = "definition_version", nullable = false)
    private Integer definitionVersion;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "last_used_at")
    private OffsetDateTime lastUsedAt;

    @PrePersist
    void onCreate() {
        createdAt = OffsetDateTime.now();
        if (confidence == null) confidence = BigDecimal.ONE;
        if (definitionVersion == null) definitionVersion = 1;
    }
}