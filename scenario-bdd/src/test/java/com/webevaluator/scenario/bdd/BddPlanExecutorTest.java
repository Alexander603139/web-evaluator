package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.uiactions.PlaywrightActions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class BddPlanExecutorTest {

    private PlaywrightActions pw;
    private BddPlanExecutor exec;

    @BeforeEach
    void setUp() {
        pw = Mockito.mock(PlaywrightActions.class);
        exec = new BddPlanExecutor(new ObjectMapper());
    }

    @Test
    void executesClickTypeExpectSequence() {
        String plan = """
                {"version":1,"actions":[
                  {"type":"click","selector":"#login"},
                  {"type":"type","selector":"#u","text":"admin"},
                  {"type":"expect","selector":"#ok","condition":"visible"}
                ]}
                """;
        var res = exec.execute(plan, pw);

        verify(pw).click("#login");
        verify(pw).fill("#u", "admin");
        verify(pw).waitForVisible("#ok");
        assertThat(res).isNotNull();
        assertThat(res.expected()).isEqualTo("виден");
        assertThat(res.actual()).isEqualTo("виден");
    }

    @Test
    void expectTextReturnsExpectedAndActual() {
        Mockito.when(pw.textContent("#msg")).thenReturn("  Hello  ");
        String plan = """
                {"version":1,"actions":[
                  {"type":"expect","selector":"#msg","condition":"text","expected":"Hello"}
                ]}
                """;
        var res = exec.execute(plan, pw);

        assertThat(res).isNotNull();
        assertThat(res.expected()).isEqualTo("Hello");
        assertThat(res.actual()).isEqualTo("Hello");
    }

    @Test
    void expectTextMismatchReturnsDifferentValues() {
        Mockito.when(pw.textContent("#msg")).thenReturn("Goodbye");
        String plan = """
                {"version":1,"actions":[
                  {"type":"expect","selector":"#msg","condition":"text","expected":"Hello"}
                ]}
                """;
        var res = exec.execute(plan, pw);

        assertThat(res.expected()).isEqualTo("Hello");
        assertThat(res.actual()).isEqualTo("Goodbye");
    }

    @Test
    void emptyPlanThrows() {
        assertThatThrownBy(() -> exec.execute("{\"version\":1,\"actions\":[]}", pw))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Пустой JSON-план");
        verifyNoInteractions(pw);
    }

    @Test
    void unknownActionTypeThrows() {
        String plan = """
                {"version":1,"actions":[{"type":"explode","selector":"#x"}]}
                """;
        assertThatThrownBy(() -> exec.execute(plan, pw))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Неизвестный тип действия");
    }

    @Test
    void unknownExpectConditionThrows() {
        String plan = """
                {"version":1,"actions":[
                  {"type":"expect","selector":"#x","condition":"quantum"}
                ]}
                """;
        assertThatThrownBy(() -> exec.execute(plan, pw))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Неизвестное условие expect");
    }

    @Test
    void multipleActionsInOrder() {
        String plan = """
                {"version":1,"actions":[
                  {"type":"click","selector":"#a"},
                  {"type":"click","selector":"#b"},
                  {"type":"click","selector":"#c"}
                ]}
                """;
        exec.execute(plan, pw);
        verify(pw).click("#a");
        verify(pw).click("#b");
        verify(pw).click("#c");
    }
}