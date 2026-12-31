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
    void quotedStringsAreNormalized() {
        assertThat(StepDefinitionNormalizer.normalize("user enters \"admin\" into login field"))
                .isEqualTo("user enters <str> into login field");
        assertThat(StepDefinitionNormalizer.normalize("user enters \"wrong\" into login field"))
                .isEqualTo("user enters <str> into login field");
    }

    @Test
    void guillemetsAreNormalized() {
        assertThat(StepDefinitionNormalizer.normalize("user enters \u00ABadmin\u00BB into login field"))
                .isEqualTo("user enters <str> into login field");
    }

    @Test
    void parenthesesAreNormalized() {
        assertThat(StepDefinitionNormalizer.normalize("click (#login)"))
                .isEqualTo("click <arg>");
        assertThat(StepDefinitionNormalizer.normalize("click (button[type=submit])"))
                .isEqualTo("click <arg>");
    }

    @Test
    void placeholdersAreNormalized() {
        assertThat(StepDefinitionNormalizer.normalize("user enters <password> into login field"))
                .isEqualTo("user enters <ph> into login field");
    }

    @Test
    void numbersAreNormalized() {
        assertThat(StepDefinitionNormalizer.normalize("scroll to 800 pixels"))
                .isEqualTo("scroll to <num> pixels");
        assertThat(StepDefinitionNormalizer.normalize("wait 500 ms"))
                .isEqualTo("wait <num> ms");
    }

    @Test
    void nullAndBlank() {
        assertThat(StepDefinitionNormalizer.normalize(null)).isEqualTo("");
        assertThat(StepDefinitionNormalizer.normalize("   ")).isEqualTo("");
    }

    @Test
    void sameShapeProducesSameKey() {
        String a = StepDefinitionNormalizer.normalize("user enters \"admin\" into login field");
        String b = StepDefinitionNormalizer.normalize("user enters \"another\" into login field");
        assertThat(a).isEqualTo(b);
    }
}