package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.scenario.bdd.ast.ExamplesAst;
import com.webevaluator.scenario.bdd.ast.FeatureAst;
import com.webevaluator.scenario.bdd.ast.ScenarioAst;
import com.webevaluator.scenario.bdd.ast.StepAst;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BddParserAstTest {

    private final BddParser parser =
            new BddParser(new BddStepRegistry(new ObjectMapper()), new ObjectMapper());

    @Test
    void simpleFeatureWithOneScenario() {
        String text = """
                Feature: Login
                  Scenario: Success
                    Given user is on login page
                    When user enters credentials
                    Then user is logged in
                """;
        FeatureAst ast = parser.parseFeature(text);

        assertThat(ast.name()).isEqualTo("Login");
        assertThat(ast.background()).isEmpty();
        assertThat(ast.scenarios()).hasSize(1);
        assertThat(ast.errors()).isEmpty();

        ScenarioAst sc = ast.scenarios().get(0);
        assertThat(sc.name()).isEqualTo("Success");
        assertThat(sc.outline()).isFalse();
        assertThat(sc.steps()).hasSize(3);
        assertThat(sc.steps().get(0).keyword()).isEqualTo("Given");
        assertThat(sc.steps().get(0).text()).isEqualTo("user is on login page");
        assertThat(sc.steps().get(0).lineNumber()).isEqualTo(3);
    }

    @Test
    void backgroundIsSeparatedFromScenarios() {
        String text = """
                Feature: Login
                  Background:
                    Given user is on login page
                    And page is loaded
                  Scenario: A
                    When click login
                  Scenario: B
                    When click cancel
                """;
        FeatureAst ast = parser.parseFeature(text);

        assertThat(ast.background()).hasSize(2);
        assertThat(ast.background().get(0).keyword()).isEqualTo("Given");
        assertThat(ast.background().get(1).keyword()).isEqualTo("Given"); // And -> Given
        assertThat(ast.scenarios()).hasSize(2);
        assertThat(ast.scenarios().get(0).steps()).hasSize(1);
        assertThat(ast.scenarios().get(1).steps()).hasSize(1);
    }

    @Test
    void scenarioOutlineWithExamples() {
        String text = """
                Feature: Login
                  Scenario Outline: Invalid password
                    Given user is on login page
                    When user enters "<password>" into login field
                    Then error is shown
                    Examples:
                      | password |
                      | wrong    |
                      | <empty>  |
                """;
        FeatureAst ast = parser.parseFeature(text);

        assertThat(ast.errors()).isEmpty();
        ScenarioAst sc = ast.scenarios().get(0);
        assertThat(sc.outline()).isTrue();
        assertThat(sc.examples()).hasSize(1);

        ExamplesAst ex = sc.examples().get(0);
        assertThat(ex.headers()).containsExactly("password");
        assertThat(ex.rows()).hasSize(2);
        assertThat(ex.rows().get(0)).containsEntry("password", "wrong");
        assertThat(ex.rows().get(1)).containsEntry("password", "<empty>");
    }

    @Test
    void multipleExamplesBlocks() {
        String text = """
                Feature: Login
                  Scenario Outline: X
                    Given user enters "<user>"
                    Examples:
                      | user |
                      | a    |
                    Examples:
                      | user |
                      | b    |
                """;
        FeatureAst ast = parser.parseFeature(text);

        assertThat(ast.errors()).isEmpty();
        ScenarioAst sc = ast.scenarios().get(0);
        assertThat(sc.examples()).hasSize(2);
        assertThat(sc.examples().get(0).rows().get(0)).containsEntry("user", "a");
        assertThat(sc.examples().get(1).rows().get(0)).containsEntry("user", "b");
    }

    @Test
    void andButResolveToPreviousKeyword() {
        String text = """
                Feature: X
                  Scenario: Y
                    Given a
                    And b
                    When c
                    And d
                    Then e
                    But f
                """;
        FeatureAst ast = parser.parseFeature(text);
        List<StepAst> steps = ast.scenarios().get(0).steps();

        assertThat(steps).extracting(StepAst::keyword)
                .containsExactly("Given", "Given", "When", "When", "Then", "Then");
        assertThat(steps).extracting(StepAst::rawKeyword)
                .containsExactly("Given", "And", "When", "And", "Then", "But");
    }

    @Test
    void commentsAreIgnored() {
        String text = """
                # top comment
                Feature: X
                  # comment inside
                  Scenario: Y
                    Given a
                """;
        FeatureAst ast = parser.parseFeature(text);
        assertThat(ast.errors()).isEmpty();
        assertThat(ast.scenarios().get(0).steps()).hasSize(1);
    }

    @Test
    void featureDescriptionAreaIsIgnored() {
        String text = """
                Feature: Login
                  As a user
                  I want to login
                  Scenario: Y
                    Given a
                """;
        FeatureAst ast = parser.parseFeature(text);
        assertThat(ast.errors()).isEmpty();
        assertThat(ast.scenarios()).hasSize(1);
    }

    @Test
    void unknownLineAfterScenarioIsError() {
        String text = """
                Feature: X
                  Scenario: Y
                    Given a
                    garbage here
                """;
        FeatureAst ast = parser.parseFeature(text);
        assertThat(ast.errors()).anyMatch(e -> e.contains("нераспознанная строка"));
    }

    @Test
    void emptyTextProducesError() {
        FeatureAst ast = parser.parseFeature("   ");
        assertThat(ast.errors()).containsExactly("Пустой текст");
    }

    @Test
    void stepOutsideScenarioIsError() {
        String text = """
                Feature: X
                  Given orphan step
                """;
        FeatureAst ast = parser.parseFeature(text);
        assertThat(ast.errors()).anyMatch(e -> e.contains("шаг вне Background/Scenario"));
    }

    @Test
    void scenarioOutlineWithoutExamplesIsError() {
        String text = """
                Feature: X
                  Scenario Outline: Y
                    Given user enters "<user>"
                """;
        FeatureAst ast = parser.parseFeature(text);
        assertThat(ast.errors()).anyMatch(e -> e.contains("нет Examples"));
    }

    @Test
    void examplesMissingPlaceholderIsError() {
        String text = """
                Feature: X
                  Scenario Outline: Y
                    Given user enters "<user>" and "<pass>"
                    Examples:
                      | user |
                      | a    |
                """;
        FeatureAst ast = parser.parseFeature(text);
        assertThat(ast.errors()).anyMatch(e -> e.contains("pass") && e.contains("не покрыты"));
    }

    @Test
    void duplicateExamplesHeadersIsError() {
        String text = """
                Feature: X
                  Scenario Outline: Y
                    Given user enters "<user>"
                    Examples:
                      | user | user |
                      | a    | b    |
                """;
        FeatureAst ast = parser.parseFeature(text);
        assertThat(ast.errors()).anyMatch(e -> e.contains("дубликат"));
    }

    @Test
    void examplesWithoutDataRowsIsError() {
        String text = """
                Feature: X
                  Scenario Outline: Y
                    Given user enters "<user>"
                    Examples:
                      | user |
                """;
        FeatureAst ast = parser.parseFeature(text);
        assertThat(ast.errors()).anyMatch(e -> e.contains("Examples без данных"));
    }

    @Test
    void backgroundWithoutScenarioIsError() {
        String text = """
                Feature: X
                  Background:
                    Given a
                """;
        FeatureAst ast = parser.parseFeature(text);
        assertThat(ast.errors()).anyMatch(e -> e.contains("Background без Scenario"));
    }

    @Test
    void andWithoutPreviousStepIsError() {
        String text = """
                Feature: X
                  Scenario: Y
                    And orphan
                """;
        FeatureAst ast = parser.parseFeature(text);
        assertThat(ast.errors()).anyMatch(e -> e.contains("And без предыдущего"));
    }

    @Test
    void existingParseStillWorksForPlainText() {
        // regression: parse() не должен быть затронут
        BddParser.ParsedScenario parsed = parser.parse(
                "заголовок страницы равен Hello\nэлемент (h1) виден");
        assertThat(parsed.steps()).hasSize(2);
        assertThat(parsed.steps().get(0).recognized()).isTrue();
        assertThat(parsed.steps().get(1).recognized()).isTrue();
    }
}