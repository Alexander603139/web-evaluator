package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BddValidationServiceTest {

    private BddValidationService service;

    @BeforeEach
    void setUp() {
        ObjectMapper om = new ObjectMapper();
        service = new BddValidationService(new BddParser(new BddStepRegistry(om), om));
    }

    @Test
    void validScenarioIsValid() {
        BddValidationResult result = service.validate(
                "открываю страницу https://example.com\n" +
                "заголовок страницы равен Example Domain");

        assertThat(result.valid()).isTrue();
        assertThat(result.format()).isEqualTo("PLAIN");
        assertThat(result.errors()).isEmpty();
        assertThat(result.steps()).hasSize(2);
        assertThat(result.steps()).allMatch(BddValidationResult.StepCheck::recognized);
        assertThat(result.steps()).allMatch(s -> s.reason() == null);
    }

    @Test
    void unrecognizedStepMakesScenarioInvalidWithReason() {
        BddValidationResult result = service.validate(
                "открываю страницу https://example.com\n" +
                "сделай что-нибудь");

        assertThat(result.valid()).isFalse();
        assertThat(result.steps().get(1).recognized()).isFalse();
        assertThat(result.steps().get(1).reason()).isEqualTo("Команда не распознана");
    }

    @Test
    void emptyScenarioIsInvalid() {
        BddValidationResult result = service.validate("  ");

        assertThat(result.valid()).isFalse();
        assertThat(result.steps()).isEmpty();
        assertThat(result.errors()).containsExactly("Нет ни одного шага");
    }
}
