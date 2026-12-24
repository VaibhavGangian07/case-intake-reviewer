package com.caseintake.llm;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApiKeyTest {

    private static final String FAKE = "test-key-0123456789";

    @Test
    void readsTheNamedVariable() {
        ApiKey key = ApiKey.fromEnvironment("GEMINI_API_KEY", Map.of("GEMINI_API_KEY", " " + FAKE + "\n")::get);
        assertThat(key.value()).isEqualTo(FAKE);
    }

    @Test
    void aMissingOrBlankVariableFailsNamingOnlyTheVariable() {
        assertThatThrownBy(() -> ApiKey.fromEnvironment("GEMINI_API_KEY", name -> null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("GEMINI_API_KEY is not set");
        assertThatThrownBy(() -> ApiKey.fromEnvironment("GEMINI_API_KEY", name -> "   "))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void neverShowsItself() {
        ApiKey key = ApiKey.fromEnvironment("K", name -> FAKE);
        assertThat(key.toString()).doesNotContain(FAKE).isEqualTo("<REDACTED>");
        assertThat(String.valueOf(key)).doesNotContain(FAKE);
    }

    @Test
    void redactsItselfFromText() {
        ApiKey key = ApiKey.fromEnvironment("K", name -> FAKE);
        assertThat(key.redact("url?key=" + FAKE + " and again " + FAKE)).isEqualTo("url?key=<REDACTED> and again <REDACTED>");
        assertThat(key.redact(null)).isNull();
    }
}
