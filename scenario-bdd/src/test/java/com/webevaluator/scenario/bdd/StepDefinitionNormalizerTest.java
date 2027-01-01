package com.webevaluator.scenario.bdd;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StepDefinitionNormalizerTest {

    @Test
    void lowercaseAndWhitespace() {
        assertThat(StepDefinitionNormalizer.normalize("  User  Enters  "))
                .isEqualTo("user enters");
    }

    @Test
    void nullAndBlank() {
        assertThat(StepDefinitionNormalizer.normalize(null)).isEqualTo("");
        assertThat(StepDefinitionNormalizer.normalize("   ")).isEqualTo("");
    }
}