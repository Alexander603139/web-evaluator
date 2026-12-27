package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BddParserTest {

    private BddParser parser;

    @BeforeEach
    void setUp() {
        ObjectMapper om = new ObjectMapper();
        parser = new BddParser(new BddStepRegistry(om), om);
    }

    @Test
    void parsesPlainTextSteps() {
        BddParser.ParsedScenario result = parser.parse(
                "открываю страницу https://example.com\n" +
                "заголовок страницы равен Example Domain");

        assertThat(result.format()).isEqualTo(BddParser.Format.PLAIN);
        assertThat(result.steps()).hasSize(2);

        BddParser.ParsedStep open = result.steps().get(0);
        assertThat(open.recognized()).isTrue();
        assertThat(open.action()).isEqualTo("navigate");
        assertThat(open.args()).containsEntry("url", "https://example.com");

        BddParser.ParsedStep title = result.steps().get(1);
        assertThat(title.recognized()).isTrue();
        assertThat(title.action()).isEqualTo("assertTitle");
        assertThat(title.args()).containsEntry("expected", "Example Domain");
    }

    @Test
    void skipsBlankLinesAndHashComments() {
        BddParser.ParsedScenario result = parser.parse(
                "# комментарий\n\n" +
                "открываю страницу https://example.com\n");

        assertThat(result.format()).isEqualTo(BddParser.Format.PLAIN);
        assertThat(result.steps()).hasSize(1);
        assertThat(result.steps().get(0).recognized()).isTrue();
    }

    @Test
    void parsesGherkinSteps() {
        BddParser.ParsedScenario result = parser.parse(
                "Feature: Логин\n" +
                "  Scenario: Успешный вход\n" +
                "    Given открываю страницу https://example.com\n" +
                "    When ввожу текст admin в поле #username\n" +
                "    And нажимаю на кнопку button[type=submit]\n" +
                "    Then заголовок страницы равен Dashboard");

        assertThat(result.format()).isEqualTo(BddParser.Format.GHERKIN);
        assertThat(result.steps()).hasSize(4);
        assertThat(result.steps()).allMatch(BddParser.ParsedStep::recognized);

        BddParser.ParsedStep fill = result.steps().get(1);
        assertThat(fill.action()).isEqualTo("fill");
        assertThat(fill.args()).containsEntry("text", "admin")
                .containsEntry("selector", "#username");

        BddParser.ParsedStep click = result.steps().get(2);
        assertThat(click.action()).isEqualTo("click");
        assertThat(click.args()).containsEntry("target", "button[type=submit]");
    }

    @Test
    void parsesQuotedTargetAsText() {
        BddParser.ParsedStep step = parser.parse("нажимаю на кнопку \"Войти\"").steps().get(0);

        assertThat(step.recognized()).isTrue();
        assertThat(step.args()).containsEntry("target", "text=Войти");
    }

    @Test
    void parsesQuotedTargetWithCssInParentheses() {
        BddParser.ParsedStep step = parser.parse("нажимаю на кнопку \"Войти\"(button.main)").steps().get(0);

        assertThat(step.recognized()).isTrue();
        assertThat(step.args()).containsEntry("target", "button.main");
    }

    @Test
    void parsesNumberWithSuffix() {
        BddParser.ParsedStep step = parser.parse("жду 500 мс").steps().get(0);

        assertThat(step.recognized()).isTrue();
        assertThat(step.action()).isEqualTo("wait");
        assertThat(step.args()).containsEntry("ms", "500");
    }

    @Test
    void reportsUnknownCommand() {
        BddParser.ParsedStep step = parser.parse("сделай что-нибудь").steps().get(0);

        assertThat(step.recognized()).isFalse();
        assertThat(step.action()).isNull();
        assertThat(step.reason()).isEqualTo("Команда не распознана");
    }

    @Test
    void reportsMissingPrefix() {
        BddParser.ParsedStep step = parser.parse("ввожу текст admin").steps().get(0);

        assertThat(step.recognized()).isFalse();
        assertThat(step.reason()).contains("в поле");
    }

    @Test
    void reportsNonNumericArgument() {
        BddParser.ParsedStep step = parser.parse("жду abc мс").steps().get(0);

        assertThat(step.recognized()).isFalse();
        assertThat(step.reason()).contains("ms");
    }

    @Test
    void reportsUrlWithoutHttps() {
        BddParser.ParsedStep step = parser.parse("открываю страницу http://example.com").steps().get(0);

        assertThat(step.recognized()).isFalse();
        assertThat(step.reason()).contains("url");
    }

    @Test
    void parsesJsonStepsObject() {
        BddParser.ParsedScenario result = parser.parse(
                "{\"steps\":[" +
                "{\"action\":\"navigate\",\"url\":\"https://example.com\"}," +
                "{\"action\":\"assertTitle\",\"expected\":\"Dashboard\"}]}");

        assertThat(result.format()).isEqualTo(BddParser.Format.JSON);
        assertThat(result.steps()).hasSize(2);
        assertThat(result.steps()).allMatch(BddParser.ParsedStep::recognized);
        assertThat(result.steps().get(0).args()).containsEntry("url", "https://example.com");
        assertThat(result.steps().get(1).args()).containsEntry("expected", "Dashboard");
    }

    @Test
    void parsesJsonArrayOfStrings() {
        BddParser.ParsedScenario result = parser.parse("[\"открываю страницу https://example.com\"]");

        assertThat(result.format()).isEqualTo(BddParser.Format.JSON);
        assertThat(result.steps()).hasSize(1);
        assertThat(result.steps().get(0).recognized()).isTrue();
    }

    @Test
    void reportsUnknownJsonAction() {
        BddParser.ParsedStep step = parser.parse("{\"steps\":[{\"action\":\"foo\"}]}").steps().get(0);

        assertThat(step.recognized()).isFalse();
        assertThat(step.reason()).isEqualTo("Неизвестное действие: foo");
    }

    @Test
    void reportsMissingJsonArgument() {
        BddParser.ParsedStep step = parser.parse("{\"steps\":[{\"action\":\"navigate\"}]}").steps().get(0);

        assertThat(step.recognized()).isFalse();
        assertThat(step.reason()).isEqualTo("Отсутствует аргумент 'url'");
    }

    @Test
    void reportsNonNumericJsonArgument() {
        BddParser.ParsedStep step = parser.parse("{\"steps\":[{\"action\":\"wait\",\"ms\":\"abc\"}]}").steps().get(0);

        assertThat(step.recognized()).isFalse();
        assertThat(step.reason()).contains("ms");
    }

    @Test
    void reportsBrokenJson() {
        BddParser.ParsedScenario result = parser.parse("{ not json");

        assertThat(result.format()).isEqualTo(BddParser.Format.JSON);
        assertThat(result.steps()).hasSize(1);
        assertThat(result.steps().get(0).recognized()).isFalse();
        assertThat(result.steps().get(0).reason()).startsWith("Некорректный JSON");
    }

    @Test
    void reportsJsonWithoutStepsArray() {
        BddParser.ParsedStep step = parser.parse("{\"foo\":1}").steps().get(0);

        assertThat(step.recognized()).isFalse();
        assertThat(step.reason()).isEqualTo("Ожидался массив шагов или поле 'steps'");
    }

    @Test
    void emptyTextHasNoSteps() {
        BddParser.ParsedScenario result = parser.parse("   \n  ");

        assertThat(result.format()).isEqualTo(BddParser.Format.PLAIN);
        assertThat(result.steps()).isEmpty();
    }
}
