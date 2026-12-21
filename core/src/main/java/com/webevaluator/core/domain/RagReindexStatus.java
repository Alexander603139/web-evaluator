package com.webevaluator.core.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "rag_reindex_status")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class RagReindexStatus {
    @Id
    @Column(name = "user_id")
    private UUID userId;

    @JsonIgnore
    @MapsId
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(nullable = false, length = 16)
    private String status; // RUNNING | COMPLETED | FAILED

    @Column(name = "model_slug", length = 100)
    private String modelSlug;

    @Column(nullable = false)
    private int processed;

    @Column(nullable = false)
    private int total;

    @Column(columnDefinition = "TEXT")
    private String error;

    @Column(name = "started_at", nullable = false, updatable = false)
    private OffsetDateTime startedAt;

    @Column(name = "finished_at")
    private OffsetDateTime finishedAt;

    @PrePersist
    void onCreate() {
        if (startedAt == null) startedAt = OffsetDateTime.now();
    }
}
