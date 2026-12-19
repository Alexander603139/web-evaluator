package com.webevaluator.ai.gateway.service;

import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.ai.gateway.model.NewAiModel;
import com.webevaluator.auth.repository.UserRepository;
import com.webevaluator.core.domain.AiModel;
import com.webevaluator.core.domain.User;
import com.webevaluator.core.domain.UserActiveAiModel;
import com.webevaluator.core.repository.AiModelRepository;
import com.webevaluator.core.repository.UserActiveAiModelRepository;
import com.webevaluator.core.security.EncryptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class AiModelService {

    private final AiModelRepository aiModelRepository;
    private final UserActiveAiModelRepository userActiveAiModelRepository;
    private final UserRepository userRepository;
    private final EncryptionService encryptionService;

    @Transactional(readOnly = true)
    public List<AiModel> listModels(String username) {
        return aiModelRepository.findByOwner_UsernameOrderByCreatedAtAsc(username);
    }

    public AiModel addModel(String username, NewAiModel data) {
        if (aiModelRepository.existsByOwner_UsernameAndSlug(username, data.slug())) {
            throw new IllegalArgumentException("Модель с таким slug уже есть в вашем реестре: " + data.slug());
        }
        User owner = findUser(username);
        AiModel model = AiModel.builder()
                .owner(owner)
                .slug(data.slug())
                .name(data.name())
                .baseUrl(data.baseUrl())
                .modelName(data.modelName())
                .dimension(data.dimension())
                .requiresPrefix(data.requiresPrefix())
                .apiKey(encryptionService.encrypt(data.apiKey())) // <--- ШИФРУЕМ
                .build();
        return aiModelRepository.save(model);
    }

    public void deleteModel(String username, UUID id) {
        AiModel model = findOwnedModel(username, id);
        aiModelRepository.delete(model);
    }

    @Transactional(readOnly = true)
    public Optional<AiModel> getActiveModel(String username) {
        return userActiveAiModelRepository.findByUser_Username(username)
                .map(UserActiveAiModel::getEmbeddingModel);
    }

    public AiModelConfig getDecryptedConfig(String username, UUID id) {
        AiModel model = findOwnedModel(username, id);
        return new AiModelConfig(
                model.getSlug(),
                model.getBaseUrl(),
                model.getModelName(),
                model.getDimension(),
                model.isRequiresPrefix(),
                encryptionService.decrypt(model.getApiKey())
        );
    }

    @Transactional(readOnly = true)
    public UserActiveAiModel getUserSelection(String username) {
        return userActiveAiModelRepository.findByUser_Username(username)
                .orElse(UserActiveAiModel.builder().build());
    }

    public UserActiveAiModel setUserSelection(String username, UUID embeddingId, UUID llmId, UUID vlmId) {
        UserActiveAiModel active = userActiveAiModelRepository.findByUser_Username(username)
                .orElseGet(() -> UserActiveAiModel.builder().user(findUser(username)).build());
        active.setEmbeddingModel(embeddingId != null ? findOwnedModel(username, embeddingId) : null);
        active.setLlmModel(llmId != null ? findOwnedModel(username, llmId) : null);
        active.setVlmModel(vlmId != null ? findOwnedModel(username, vlmId) : null);
        return userActiveAiModelRepository.save(active);
    }

    public AiModel setActiveModel(String username, UUID id) {
        AiModel model = findOwnedModel(username, id);
        UserActiveAiModel active = userActiveAiModelRepository.findByUser_Username(username)
                .orElseGet(() -> UserActiveAiModel.builder().user(findUser(username)).build());
        active.setEmbeddingModel(model);
        userActiveAiModelRepository.save(active);
        return model;
    }

    private AiModel findOwnedModel(String username, UUID id) {
        return aiModelRepository.findByIdAndOwner_Username(id, username)
                .orElseThrow(() -> new IllegalArgumentException("Модель не найдена"));
    }

    private User findUser(String username) {
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("Пользователь не найден: " + username));
    }
}
