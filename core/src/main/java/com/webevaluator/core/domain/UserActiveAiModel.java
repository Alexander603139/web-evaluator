package com.webevaluator.core.domain;

import jakarta.persistence.*;
import lombok.*;

import java.util.UUID;

@Entity
@Table(name = "user_active_ai_model")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class UserActiveAiModel {
    @Id
    private UUID userId;

    @OneToOne(optional = false)
    @MapsId
    @JoinColumn(name = "user_id")
    private User user;

    @ManyToOne
    @JoinColumn(name = "embedding_model_id")
    private AiModel embeddingModel;

    @ManyToOne
    @JoinColumn(name = "llm_model_id")
    private AiModel llmModel;

    @ManyToOne
    @JoinColumn(name = "vlm_model_id")
    private AiModel vlmModel;
}
