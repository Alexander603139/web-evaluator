package com.webevaluator.orchestrator.scenario;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.core.domain.Job;
import com.webevaluator.core.domain.User;
import com.webevaluator.core.exception.SeedRunException;
import com.webevaluator.core.repository.AiModelRepository;
import com.webevaluator.core.scenario.SeedRunPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component("monkey_aiSeedRunPolicy")
@RequiredArgsConstructor
public class MonkeyAiSeedRunPolicy implements SeedRunPolicy {

    private final AiModelRepository aiModelRepository;
    private final ObjectMapper objectMapper;

    @Override
    public void validateSource(Job source, User user) {
        JsonNode aiOpts;
        try {
            aiOpts = objectMapper.readTree(source.getRequestParams()).path("aiOptions");
        } catch (Exception e) {
            return;
        }
        checkModel(aiOpts.path("embeddingModelId").asText(null), user);
        checkModel(aiOpts.path("llmModelId").asText(null), user);
        checkModel(aiOpts.path("vlmModelId").asText(null), user);
    }

    private void checkModel(String id, User user) {
        if (id == null || id.isBlank()) return;
        UUID modelId;
        try {
            modelId = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw unavailable(id);
        }
        boolean owned = aiModelRepository.findByIdAndOwner_Username(modelId, user.getUsername()).isPresent();
        if (!owned) {
            throw unavailable(id);
        }
    }

    private SeedRunException unavailable(String id) {
        return new SeedRunException(400, "SEED_AI_MODEL_UNAVAILABLE",
                "Исходная задача использовала модель " + id
                        + ", которой нет в вашем реестре. Без неё параметры исходной задачи нельзя выполнить, "
                        + "поэтому запуск по seed невозможен");
    }
}
