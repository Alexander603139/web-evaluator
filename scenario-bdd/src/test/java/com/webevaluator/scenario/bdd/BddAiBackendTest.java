package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.ai.gateway.service.AiModelService;
import com.webevaluator.ai.gateway.service.ChatService;
import com.webevaluator.auth.repository.UserRepository;
import com.webevaluator.core.domain.DefinitionSource;
import com.webevaluator.core.domain.StepDefinitionRegistryEntry;
import com.webevaluator.core.domain.StepType;
import com.webevaluator.core.domain.User;
import com.webevaluator.core.scenario.ScenarioContext;
import com.webevaluator.core.scenario.ScenarioResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BddAiBackendTest {

    private BddScenarioEngine baseEngine;
    private ChatService chatService;
    private AiModelService aiModelService;
    private StepDefinitionRegistryService registryService;
    private UserRepository userRepository;
    private BddAiBackend backend;
    private ObjectMapper om;
    private User user;
    private AiModelConfig llmConfig;

    @BeforeEach
    void setUp() {
        om = new ObjectMapper();
        baseEngine = Mockito.mock(BddScenarioEngine.class);
        chatService = Mockito.mock(ChatService.class);
        aiModelService = Mockito.mock(AiModelService.class);
        registryService = Mockito.mock(StepDefinitionRegistryService.class);
        userRepository = Mockito.mock(UserRepository.class);

        BddParser parser = new BddParser(new BddStepRegistry(om), om);
        backend = new BddAiBackend(baseEngine, parser, chatService, om,
                aiModelService, registryService, userRepository);

        user = new User();
        user.setId(UUID.randomUUID());
        user.setUsername("test");

        llmConfig = new AiModelConfig("test-llm", "http://llm", "gpt-4", null, false, "key");

        when(baseEngine.execute(any())).thenReturn(ScenarioResult.builder().steps(List.of()).build());
        when(userRepository.findByUsername("test")).thenReturn(Optional.of(user));
    }

    @Test
    void gherkinStepRecognizedByLegacy_noAiCall() throws Exception {
        ScenarioContext ctx = ctx(
                "{\"gherkinText\":\"Feature: F\\n  Scenario: S\\n    Given заголовок страницы равен Hello\"}");

        backend.runBase(ctx, om.readTree("{}"), null, false);

        JsonNode step = om.readTree(ctx.getEffectiveConfig()).path("resolvedSteps").get(0);
        assertThat(step.path("action").asText()).isEqualTo("assertTitle");
        verify(chatService, never()).chatJson(any(), any(), any());
    }

    @Test
    void unrecognizedStepWithoutAi_unresolved() throws Exception {
        ScenarioContext ctx = ctx(
                "{\"gherkinText\":\"Feature: F\\n  Scenario: S\\n    Given unknown phrase here\"}");

        backend.runBase(ctx, om.readTree("{}"), null, false);

        JsonNode step = om.readTree(ctx.getEffectiveConfig()).path("resolvedSteps").get(0);
        assertThat(step.path("action").asText()).isEqualTo("unresolved");
    }

    @Test
    void aiStepGenerationEnabled_planGeneratedAndCached() throws Exception {
        String planJson = "{\"version\":1,\"actions\":[{\"type\":\"click\",\"selector\":\"#login\"}]}";
        when(chatService.chatJson(any(), any(), any())).thenReturn(planJson);
        when(aiModelService.getDecryptedConfig(eq("test"), any())).thenReturn(llmConfig);
        when(registryService.lookup(any(), any(), any(), anyBoolean())).thenReturn(Optional.empty());

        UUID llmId = UUID.randomUUID();
        String cfg = "{\"gherkinText\":\"Feature: F\\n  Scenario: S\\n    Given unknown phrase here\","
                + "\"aiOptions\":{\"enableAiStepGeneration\":true,\"llmModelId\":\"" + llmId + "\"}}";
        ScenarioContext ctx = ctx(cfg);

        backend.runBase(ctx, om.readTree(cfg).path("aiOptions"), null, false);

        JsonNode step = om.readTree(ctx.getEffectiveConfig()).path("resolvedSteps").get(0);
        assertThat(step.path("action").asText()).isEqualTo("plan");
        assertThat(step.path("args").path("plan").asText()).contains("click");

        verify(registryService).save(eq(user.getId()), eq("unknown phrase here"), eq(StepType.Given),
                eq(DefinitionSource.AI_GENERATED), eq(planJson),
                any(BigDecimal.class), eq("bdd-ai-plan-v1"), eq(llmId), eq(1));
    }

    @Test
    void cachedAiPlanIsReused_noLlmCall() throws Exception {
        String cachedPlan = "{\"version\":1,\"actions\":[{\"type\":\"expect\",\"selector\":\"h1\",\"condition\":\"visible\"}]}";
        StepDefinitionRegistryEntry entry = StepDefinitionRegistryEntry.builder()
                .id(UUID.randomUUID())
                .user(user)
                .normalizedPhrase("unknown phrase here")
                .stepType(StepType.Given)
                .source(DefinitionSource.AI_GENERATED)
                .definitionRef(cachedPlan)
                .confidence(new BigDecimal("0.8"))
                .promptVersion("bdd-ai-plan-v1")
                .definitionVersion(1)
                .build();

        when(registryService.lookup(any(), any(), any(), anyBoolean())).thenReturn(Optional.of(entry));

        UUID llmId = UUID.randomUUID();
        String cfg = "{\"gherkinText\":\"Feature: F\\n  Scenario: S\\n    Given unknown phrase here\","
                + "\"aiOptions\":{\"enableAiStepGeneration\":true,\"llmModelId\":\"" + llmId + "\"}}";
        ScenarioContext ctx = ctx(cfg);

        backend.runBase(ctx, om.readTree(cfg).path("aiOptions"), null, false);

        JsonNode step = om.readTree(ctx.getEffectiveConfig()).path("resolvedSteps").get(0);
        assertThat(step.path("action").asText()).isEqualTo("plan");
        assertThat(step.path("args").path("plan").asText()).contains("expect");
        verify(chatService, never()).chatJson(any(), any(), any());
        verify(registryService).touch(entry.getId());
    }

    @Test
    void llmReturnsInvalidJson_unresolved() throws Exception {
        when(chatService.chatJson(any(), any(), any())).thenReturn("not json at all");
        when(aiModelService.getDecryptedConfig(eq("test"), any())).thenReturn(llmConfig);
        when(registryService.lookup(any(), any(), any(), anyBoolean())).thenReturn(Optional.empty());

        UUID llmId = UUID.randomUUID();
        String cfg = "{\"gherkinText\":\"Feature: F\\n  Scenario: S\\n    Given unknown phrase here\","
                + "\"aiOptions\":{\"enableAiStepGeneration\":true,\"llmModelId\":\"" + llmId + "\"}}";
        ScenarioContext ctx = ctx(cfg);

        backend.runBase(ctx, om.readTree(cfg).path("aiOptions"), null, false);

        JsonNode step = om.readTree(ctx.getEffectiveConfig()).path("resolvedSteps").get(0);
        assertThat(step.path("action").asText()).isEqualTo("unresolved");
    }

    private ScenarioContext ctx(String scenarioConfig) {
        return ScenarioContext.builder()
                .jobId(UUID.randomUUID())
                .targetUrl("https://example.com")
                .scenarioConfig(scenarioConfig)
                .username("test")
                .build();
    }
}