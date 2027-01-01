package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BddAiPreviewServiceTest {

    private BddAiPreviewService service;

    @BeforeEach
    void setUp() {
        ObjectMapper om = new ObjectMapper();
        BddParser parser = new BddParser(new BddStepRegistry(om), om);
        service = new BddAiPreviewService(parser);
    }

    @Test
    void emptyGherkin_invalid() {
        var res = service.preview("   ");
        assertThat(res.valid()).isFalse();
        assertThat(res.errors()).contains("Пустой gherkinText");
    }

    @Test
    void recognizedSteps_markedFound_withLocator() {
        String gherkin = """
                Feature: F
                  Scenario: S
                    Given заголовок страницы равен Hello
                    When нажимаю на кнопку (#login)
                """;
        var res = service.preview(gherkin);

        assertThat(res.valid()).isTrue();
        assertThat(res.errors()).isEmpty();
        assertThat(res.steps()).hasSize(2);

        var s0 = res.steps().get(0);
        assertThat(s0.mappingStatus()).isEqualTo("FOUND");
        assertThat(s0.action()).isEqualTo("assertTitle");
        assertThat(s0.scenarioName()).isEqualTo("S");
        assertThat(s0.featureName()).isEqualTo("F");

        var s1 = res.steps().get(1);
        assertThat(s1.mappingStatus()).isEqualTo("FOUND");
        assertThat(s1.action()).isEqualTo("click");
        assertThat(s1.plannedLocator()).isEqualTo("#login");
    }

    @Test
    void unrecognizedStep_markedNeedsAi() {
        String gherkin = """
                Feature: F
                  Scenario: S
                    Given unknown phrase here
                """;
        var res = service.preview(gherkin);
        assertThat(res.steps()).hasSize(1);
        assertThat(res.steps().get(0).mappingStatus()).isEqualTo("NEEDS_AI");
        assertThat(res.steps().get(0).plannedLocator()).isEqualTo("будет сгенерирован");
    }

    @Test
    void outlineExpandedAcrossExamples() {
        String gherkin = """
                Feature: F
                  Scenario Outline: T
                    Given заголовок страницы равен <t>
                    Examples:
                      | t |
                      | A |
                      | B |
                """;
        var res = service.preview(gherkin);
        assertThat(res.steps()).hasSize(2);
        assertThat(res.steps().get(0).scenarioIndex()).isEqualTo(0);
        assertThat(res.steps().get(1).scenarioIndex()).isEqualTo(1);
        assertThat(res.steps().get(0).gherkinLine()).contains("A");
        assertThat(res.steps().get(1).gherkinLine()).contains("B");
    }

    @Test
    void backgroundAddedToEachScenario() {
        String gherkin = """
                Feature: F
                  Background:
                    Given заголовок страницы равен Hello
                  Scenario: A
                    Then элемент (h1) виден
                  Scenario: B
                    Then элемент (h2) виден
                """;
        var res = service.preview(gherkin);
        assertThat(res.steps()).hasSize(4);
        assertThat(res.steps().get(0).scenarioName()).isEqualTo("A");
        assertThat(res.steps().get(2).scenarioName()).isEqualTo("B");
    }

    @Test
    void syntaxError_invalidWithErrors() {
        String gherkin = """
                Feature: F
                  Scenario Outline: T
                    Given заголовок страницы равен <t>
                """; // нет Examples
        var res = service.preview(gherkin);
        assertThat(res.valid()).isFalse();
        assertThat(res.errors()).anyMatch(e -> e.contains("нет Examples"));
    }
}
