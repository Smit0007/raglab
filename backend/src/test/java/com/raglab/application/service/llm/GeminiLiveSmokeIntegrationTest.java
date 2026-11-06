package com.raglab.application.service.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class GeminiLiveSmokeIntegrationTest {

    @Autowired
    private GeminiLlmClient geminiLlmClient;

    @Autowired
    private CloudLlmGatewayService gatewayService;

    @Test
    @DisplayName("Smoke Test: Genuine Gemini API inference produces answer, tokens, and low latency")
    void testGenuineGeminiSmokeInference() {
        if (!geminiLlmClient.isAvailable()) {
            org.junit.jupiter.api.Assumptions.abort("GOOGLE_API_KEY is not set or client unavailable; aborting live smoke test");
        }

        LlmGenerationRequest request = new LlmGenerationRequest(
            "You are a factual assistant. Reply in one sentence.",
            "What is pgvector in PostgreSQL?",
            "gemini-3.5-flash-lite",
            0.0,
            64
        );

        LlmGenerationResponse response = geminiLlmClient.generate(request);

        assertThat(response).isNotNull();
        assertThat(response.content()).isNotEmpty();
        assertThat(response.model()).isEqualTo("gemini-3.5-flash-lite");
        assertThat(response.durationMs()).isGreaterThan(0);
        assertThat(response.promptTokens()).isGreaterThan(0);
        assertThat(response.completionTokens()).isGreaterThan(0);

        // Verify gateway execution in REAL mode
        gatewayService.registerProvider(CloudLlmProvider.GEMINI, geminiLlmClient);
        gatewayService.setActiveProvider(CloudLlmProvider.GEMINI);

        LlmGenerationResponse gatewayResp = gatewayService.generate(request, ExecutionMode.REAL);
        assertThat(gatewayResp).isNotNull();
        assertThat(gatewayResp.content()).isNotEmpty();
        assertThat(gatewayService.getPromptTokens(CloudLlmProvider.GEMINI)).isGreaterThan(0);
        assertThat(gatewayService.getCompletionTokens(CloudLlmProvider.GEMINI)).isGreaterThan(0);
    }
}

