package com.webevaluator.ai.gateway.service;

import com.webevaluator.ai.gateway.exception.EmbeddingException;
import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.core.domain.AiModel;
import com.webevaluator.core.security.EncryptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ActiveModelProvider {

    private final AiModelService aiModelService;
    private final EncryptionService encryptionService;

    public AiModelConfig getActiveModelConfig(String username) {
        AiModel model = aiModelService.getActiveModel(username)
                .orElseThrow(() -> new EmbeddingException("Не выбрана активная AI-модель. Выберите её в разделе «Профиль»"));
        return new AiModelConfig(
                model.getSlug(),
                model.getBaseUrl(),
                model.getModelName(),
                model.getDimension(),
                model.isRequiresPrefix(),
                encryptionService.decrypt(model.getApiKey()) // <--- РАСШИФРОВЫВАЕМ
        );
    }
}
