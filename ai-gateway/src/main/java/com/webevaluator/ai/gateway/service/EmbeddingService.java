package com.webevaluator.ai.gateway.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.webevaluator.ai.gateway.exception.EmbeddingException;
import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.ai.gateway.model.TextKind;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Service
@RequiredArgsConstructor
public class EmbeddingService {

    private static final int MAX_CONCURRENCY = 3;
    private static final int MAX_RETRIES = 3;
    private static final long BASE_DELAY_MS = 1000;

    private final ActiveModelProvider activeModelProvider;

    private final RestClient restClient = RestClient.create();
    private final ExecutorService executor = Executors.newFixedThreadPool(MAX_CONCURRENCY);

    public List<float[]> embed(String username, List<String> texts, TextKind kind) {
        AiModelConfig config = activeModelProvider.getActiveModelConfig(username);
        return embedWithConfig(config, texts, kind);
    }

    public List<float[]> embedWithConfig(AiModelConfig config, List<String> texts, TextKind kind) {
        if (texts.isEmpty()) return List.of();
        for (String text : texts) {
            if (text == null || text.isBlank()) throw new IllegalArgumentException("Пустой текст нельзя векторизовать");
        }
        List<CompletableFuture<float[]>> futures = new ArrayList<>();
        for (String text : texts) {
            String input = config.requiresPrefix() ? kind.prefix() + ": " + text : text;
            futures.add(CompletableFuture.supplyAsync(() -> requestWithRetry(config, input), executor));
        }
        try {
            return futures.stream().map(CompletableFuture::join).toList();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException cause) throw cause;
            throw e;
        }
    }

    private float[] requestWithRetry(AiModelConfig config, String input) {
        for (int attempt = 0; ; attempt++) {
            try {
                return requestOnce(config, input);
            } catch (RestClientResponseException e) {
                int status = e.getStatusCode().value();
                boolean retryable = status == 429 || status >= 500;
                if (!retryable || attempt + 1 >= MAX_RETRIES) {
                    throw new EmbeddingException(
                            "Ошибка API модели " + config.slug() + ": HTTP " + status, e);
                }
                sleep(BASE_DELAY_MS << attempt);
            } catch (ResourceAccessException e) {
                throw new EmbeddingException("Сеть недоступна для модели " + config.slug(), e);
            }
        }
    }

    public int testConnection(String baseUrl, String modelName, String apiKey) {
        // Создаем временный конфиг (dimension = null, чтобы пропустить проверку)
        AiModelConfig config = new AiModelConfig("test", baseUrl, modelName, null, false, apiKey);
        float[] embedding = requestWithRetry(config, "test");
        return embedding.length;
    }

    private float[] requestOnce(AiModelConfig config, String input) {
        EmbeddingsResponse response = restClient.post()
                .uri(config.baseUrl() + "/embeddings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + config.apiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("model", config.modelName(), "input", input))
                .retrieve()
                .body(EmbeddingsResponse.class);

        if (response == null || response.data() == null || response.data().isEmpty()) {
            throw new EmbeddingException("Пустой ответ от модели " + config.slug());
        }
        float[] embedding = response.data().get(0).embedding();
        if (embedding == null || (config.dimension() != null && embedding.length != config.dimension())) {
            throw new EmbeddingException("Размерность вектора не совпадает с реестром для модели " + config.slug());
        }
        return embedding;
    }

    private void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EmbeddingException("Прервано ожидание повторной попытки", e);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record EmbeddingsResponse(List<EmbeddingItem> data) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record EmbeddingItem(float[] embedding) {
    }
}
