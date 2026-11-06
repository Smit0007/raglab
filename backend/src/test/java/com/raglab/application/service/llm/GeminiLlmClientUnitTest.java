package com.raglab.application.service.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiLlmClientUnitTest {

    @Test
    @DisplayName("GeminiLlmClient marks itself unavailable when API key is null or empty")
    void testUnavailableWithoutApiKey() {
        GeminiLlmClient client = new GeminiLlmClient("", "gemini-3.5-flash-lite", 0.0, 1024, 30000, 3);
        assertThat(client.isAvailable()).isFalse();

        LlmGenerationRequest request = new LlmGenerationRequest(
            "System prompt",
            "User question",
            "gemini-3.5-flash-lite",
            0.0,
            128
        );

        assertThatThrownBy(() -> client.generate(request))
            .isInstanceOf(LlmProviderUnavailableException.class)
            .hasMessageContaining("GOOGLE_API_KEY is not configured");
    }

    @Test
    @DisplayName("GeminiLlmClient initializes with provided model and configuration")
    void testConfigInitialization() {
        GeminiLlmClient client = new GeminiLlmClient("test-key", "gemini-3.5-flash-lite", 0.2, 512, 15000, 2);
        assertThat(client.isAvailable()).isTrue();
        assertThat(client.getDefaultModel()).isEqualTo("gemini-3.5-flash-lite");
    }
}

