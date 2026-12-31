package com.webevaluator.scenario.bdd;

import com.webevaluator.core.domain.AiModel;
import com.webevaluator.core.domain.DefinitionSource;
import com.webevaluator.core.domain.StepDefinitionRegistryEntry;
import com.webevaluator.core.domain.StepType;
import com.webevaluator.core.domain.User;
import com.webevaluator.core.repository.StepDefinitionRegistryRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StepDefinitionRegistryServiceTest {

    private StepDefinitionRegistryRepository repository;
    private EntityManager em;
    private StepDefinitionRegistryService service;

    @BeforeEach
    void setUp() {
        repository = Mockito.mock(StepDefinitionRegistryRepository.class);
        em = Mockito.mock(EntityManager.class);
        service = new StepDefinitionRegistryService(repository, em);
    }

    @Test
    void lookupReturnsUserEntryFirstEvenIfGlobalExists() {
        UUID userId = UUID.randomUUID();
        var userEntry = entry(userId, "user enters <str> into login field", StepType.When);
        var globalEntry = entry(null, "user enters <str> into login field", StepType.When);

        when(repository.findFirstByNormalizedPhraseAndStepTypeAndUser_IdOrderByCreatedAtDesc(
                "user enters <str> into login field", StepType.When, userId))
                .thenReturn(Optional.of(userEntry));

        var result = service.lookup("user enters \"admin\" into login field",
                StepType.When, userId, false);

        assertThat(result).isPresent();
        assertThat(result.get().getUser()).isNotNull();
        verify(repository, never())
                .findFirstByNormalizedPhraseAndStepTypeAndUserIsNullOrderByCreatedAtDesc(
                        any(), any());
    }

    @Test
    void lookupFallsBackToGlobalWhenNoUserEntry() {
        UUID userId = UUID.randomUUID();
        var globalEntry = entry(null, "click <arg>", StepType.When);

        when(repository.findFirstByNormalizedPhraseAndStepTypeAndUser_IdOrderByCreatedAtDesc(
                "click <arg>", StepType.When, userId))
                .thenReturn(Optional.empty());
        when(repository.findFirstByNormalizedPhraseAndStepTypeAndUserIsNullOrderByCreatedAtDesc(
                "click <arg>", StepType.When))
                .thenReturn(Optional.of(globalEntry));

        var result = service.lookup("click (#login)", StepType.When, userId, false);

        assertThat(result).isPresent();
        assertThat(result.get().getUser()).isNull();
    }

    @Test
    void lookupMyOnlySkipsGlobal() {
        UUID userId = UUID.randomUUID();

        when(repository.findFirstByNormalizedPhraseAndStepTypeAndUser_IdOrderByCreatedAtDesc(
                "click <arg>", StepType.When, userId))
                .thenReturn(Optional.empty());

        var result = service.lookup("click (#login)", StepType.When, userId, true);

        assertThat(result).isEmpty();
        verify(repository, never())
                .findFirstByNormalizedPhraseAndStepTypeAndUserIsNullOrderByCreatedAtDesc(
                        any(), any());
    }

    @Test
    void lookupNormalizesPhraseBeforeQuery() {
        when(repository.findFirstByNormalizedPhraseAndStepTypeAndUserIsNullOrderByCreatedAtDesc(
                "user enters <str> into login field", StepType.When))
                .thenReturn(Optional.of(entry(null, "x", StepType.When)));

        service.lookup("  USER ENTERS \"admin\" INTO LOGIN FIELD  ",
                StepType.When, null, false);

        verify(repository, times(1))
                .findFirstByNormalizedPhraseAndStepTypeAndUserIsNullOrderByCreatedAtDesc(
                        "user enters <str> into login field", StepType.When);
    }

    @Test
    void saveCreatesNewWhenNotFound() {
        when(repository.findFirstByNormalizedPhraseAndStepTypeAndUserIsNullOrderByCreatedAtDesc(
                "click <arg>", StepType.When)).thenReturn(Optional.empty());
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        var saved = service.save(null, "click (#login)", StepType.When,
                DefinitionSource.MANUAL, "click", BigDecimal.ONE, null, null, 1);

        assertThat(saved.getNormalizedPhrase()).isEqualTo("click <arg>");
        assertThat(saved.getSource()).isEqualTo(DefinitionSource.MANUAL);
        assertThat(saved.getDefinitionRef()).isEqualTo("click");
        assertThat(saved.getDefinitionVersion()).isEqualTo(1);
        verify(repository, times(1)).save(any());
    }

    @Test
    void saveUpdatesExistingWhenFound() {
        var existing = entry(null, "click <arg>", StepType.When);
        existing.setDefinitionRef("old");
        when(repository.findFirstByNormalizedPhraseAndStepTypeAndUserIsNullOrderByCreatedAtDesc(
                "click <arg>", StepType.When)).thenReturn(Optional.of(existing));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        var saved = service.save(null, "click (#login)", StepType.When,
                DefinitionSource.MANUAL, "click", new BigDecimal("0.950"),
                null, null, 1);

        assertThat(saved.getDefinitionRef()).isEqualTo("click");
        assertThat(saved.getConfidence()).isEqualByComparingTo("0.950");
        verify(repository, times(1)).save(existing);
    }

    @Test
    void saveAiGeneratedUsesFullKey() {
        UUID userId = UUID.randomUUID();
        UUID modelId = UUID.randomUUID();
        when(repository
                .findFirstByUser_IdAndNormalizedPhraseAndStepTypeAndPromptVersionAndModel_IdAndDefinitionVersionOrderByCreatedAtDesc(
                        eq(userId), eq("user enters <str> into login field"), eq(StepType.When),
                        eq("bdd-ai-plan-v1"), eq(modelId), eq(1)))
                .thenReturn(Optional.empty());
        when(em.getReference(eq(User.class), eq(userId))).thenReturn(new User());
        when(em.getReference(eq(AiModel.class), eq(modelId))).thenReturn(new AiModel());
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        var saved = service.save(userId, "user enters \"admin\" into login field", StepType.When,
                DefinitionSource.AI_GENERATED, "{\"version\":1,\"actions\":[]}",
                new BigDecimal("0.920"), "bdd-ai-plan-v1", modelId, 1);

        assertThat(saved.getUser()).isNotNull();
        assertThat(saved.getModel()).isNotNull();
        assertThat(saved.getPromptVersion()).isEqualTo("bdd-ai-plan-v1");
        assertThat(saved.getDefinitionVersion()).isEqualTo(1);
    }

    @Test
    void saveBlankPhraseThrows() {
        try {
            service.save(null, "   ", StepType.When, DefinitionSource.MANUAL,
                    "click", BigDecimal.ONE, null, null, 1);
            org.junit.jupiter.api.Assertions.fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertThat(expected.getMessage()).contains("phrase");
        }
    }

    @Test
    void touchUpdatesLastUsedAt() {
        var e = entry(null, "click <arg>", StepType.When);
        e.setLastUsedAt(null);
        when(repository.findById(e.getId())).thenReturn(Optional.of(e));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.touch(e.getId());

        assertThat(e.getLastUsedAt()).isNotNull();
        verify(repository, times(1)).save(e);
    }

    private static StepDefinitionRegistryEntry entry(UUID userId, String normalized, StepType type) {
        User u = userId == null ? null : new User();
        if (u != null) u.setId(userId);
        return StepDefinitionRegistryEntry.builder()
                .id(UUID.randomUUID())
                .user(u)
                .normalizedPhrase(normalized)
                .stepType(type)
                .source(DefinitionSource.MANUAL)
                .definitionRef("click")
                .confidence(BigDecimal.ONE)
                .definitionVersion(1)
                .build();
    }
}