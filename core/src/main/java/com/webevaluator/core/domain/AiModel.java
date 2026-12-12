package com.webevaluator.core.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "ai_models")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class AiModel {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private User owner;

    @Column(nullable = false, length = 100)
    private String slug;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(name = "base_url", nullable = false, length = 500)
    private String baseUrl;

    @Column(name = "model_name", nullable = false, length = 255)
    private String modelName;

    @Column(nullable = true)
    private Integer dimension;

    @Column(name = "requires_prefix", nullable = false)
    private boolean requiresPrefix;

    @Column(name = "api_key", nullable = false, length = 500)
    private String apiKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @PrePersist
    void onCreate() {
        createdAt = OffsetDateTime.now();
    }
}
