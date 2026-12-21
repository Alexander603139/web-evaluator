package com.webevaluator.ai.gateway.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.webevaluator.ai.gateway.exception.EmbeddingException;
import com.webevaluator.ai.gateway.model.AiModelConfig;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Base64;
import java.util.List;
import java.util.Map;

@Service
public class ChatService {

    private final RestClient restClient = RestClient.create();

    public String chat(AiModelConfig config, String userPrompt) {
        return callChat(config, List.of(Map.of("role", "user", "content", userPrompt)), false);
    }

    public String chatVision(AiModelConfig config, String userPrompt, byte[] imageBytes) {
        String dataUrl = "data:image/png;base64," + Base64.getEncoder().encodeToString(imageBytes);
        List<Map<String, Object>> content = List.of(
                Map.of("type", "text", "text", userPrompt),
                Map.of("type", "image_url", "image_url", Map.of("url", dataUrl))
        );
        return callChat(config, List.of(Map.of("role", "user", "content", content)), false);
    }

    public String chatVisionJson(AiModelConfig config, String userPrompt, byte[] imageBytes) {
        String dataUrl = "data:image/png;base64," + Base64.getEncoder().encodeToString(imageBytes);
        List<Map<String, Object>> content = List.of(
                Map.of("type", "text", "text", userPrompt),
                Map.of("type", "image_url", "image_url", Map.of("url", dataUrl))
        );
        return callChat(config, List.of(Map.of("role", "user", "content", content)), true);
    }

    public void testChat(AiModelConfig config) {
        chat(config, "ping");
    }

    public void testVision(AiModelConfig config) {
        // 1x1 белый PNG
        byte[] png1x1 = Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
        chatVision(config, "ok", png1x1);
    }

    private String callChat(AiModelConfig config, List<Map<String, Object>> messages, boolean jsonMode) {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("model", config.modelName());
        body.put("messages", messages);
        if (jsonMode) body.put("response_format", Map.of("type", "json_object"));
        try {
            ChatResponse resp = restClient.post()
                    .uri(config.baseUrl() + "/chat/completions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + config.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(ChatResponse.class);

            if (resp == null || resp.choices() == null || resp.choices().isEmpty()
                    || resp.choices().get(0).message() == null
                    || resp.choices().get(0).message().content() == null) {
                throw new EmbeddingException("Пустой ответ от модели " + config.slug());
            }
            return resp.choices().get(0).message().content();
        } catch (RestClientResponseException e) {
            throw new EmbeddingException("Ошибка API модели " + config.slug() + ": HTTP " + e.getStatusCode().value(), e);
        } catch (ResourceAccessException e) {
            throw new EmbeddingException("Сеть недоступна для модели " + config.slug(), e);
        }
    }

    public String chatJson(AiModelConfig config, String systemPrompt, String userPrompt) {
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)
        );
        try {
            ChatResponse resp = restClient.post()
                    .uri(config.baseUrl() + "/chat/completions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + config.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "model", config.modelName(),
                            "messages", messages,
                            "response_format", Map.of("type", "json_object")
                    ))
                    .retrieve()
                    .body(ChatResponse.class);
            if (resp == null || resp.choices() == null || resp.choices().isEmpty()
                    || resp.choices().get(0).message() == null
                    || resp.choices().get(0).message().content() == null) {
                throw new EmbeddingException("Пустой ответ от модели " + config.slug());
            }
            return resp.choices().get(0).message().content();
        } catch (RestClientResponseException e) {
            throw new EmbeddingException("Ошибка API модели " + config.slug() + ": HTTP " + e.getStatusCode().value(), e);
        } catch (ResourceAccessException e) {
            throw new EmbeddingException("Сеть недоступна для модели " + config.slug(), e);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChatResponse(List<Choice> choices) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Choice(Message message) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Message(String content) {}
}