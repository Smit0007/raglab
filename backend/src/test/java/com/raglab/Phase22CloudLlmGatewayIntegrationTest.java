package com.raglab;

import com.raglab.application.service.llm.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
public class Phase22CloudLlmGatewayIntegrationTest {

    @Autowired
    private CloudLlmGatewayService gatewayService;

    @BeforeEach
    void setUp() {
        gatewayService.setActiveProvider(CloudLlmProvider.OLLAMA);
    }

    @org.junit.jupiter.api.AfterEach
    void tearDown() {
        gatewayService.setActiveProvider(CloudLlmProvider.OLLAMA);
    }

    @Test
    @DisplayName("Verify gateway routes requests and records token metrics")
    void testGatewayGenerationAndMetrics() {
        LlmGenerationRequest request = new LlmGenerationRequest(
            "You are a helpful assistant.",
            "What is pgvector?",
            "llama3.2",
            0.7,
            256
        );

        LlmGenerationResponse response = gatewayService.generate(request);
        assertThat(response).isNotNull();
        assertThat(response.content()).isNotEmpty();

        assertThat(gatewayService.getPromptTokens(CloudLlmProvider.OLLAMA)).isGreaterThan(0);
        assertThat(gatewayService.getCompletionTokens(CloudLlmProvider.OLLAMA)).isGreaterThan(0);
    }

    @Test
    @DisplayName("Verify zero-downtime provider switching and circuit breaker fallback")
    void testProviderSwitchingAndFallback() {
        // Register mock OpenAI provider that is currently offline/unavailable
        LlmClient offlineOpenAi = new LlmClient() {
            @Override
            public LlmGenerationResponse generate(LlmGenerationRequest request) {
                throw new IllegalStateException("OpenAI API unreachable");
            }

            @Override
            public boolean isAvailable() {
                return false;
            }
        };

        gatewayService.registerProvider(CloudLlmProvider.OPENAI, offlineOpenAi);
        gatewayService.setActiveProvider(CloudLlmProvider.OPENAI);

        // When requesting generation, gateway detects OpenAI is unavailable and cleanly falls back to default
        LlmGenerationRequest request = new LlmGenerationRequest(
            "You are a helpful assistant.",
            "Explain HNSW indexing.",
            "llama3.2",
            0.7,
            256
        );

        LlmGenerationResponse response = gatewayService.generate(request);
        assertThat(response).isNotNull();
        assertThat(response.content()).isNotEmpty();
    }
}
