package com.raglab.application.service.embedding;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiEmbeddingProviderUnitTest {

    @Test
    @DisplayName("GeminiEmbeddingProvider marks itself unavailable and falls back deterministically when API key is empty")
    void testFallbackWithoutApiKey() {
        GeminiEmbeddingProvider provider = new GeminiEmbeddingProvider("", "gemini-embedding-001", 768, 30000, 3, false);

        assertThat(provider.isAvailable()).isFalse();
        assertThat(provider.getDimension()).isEqualTo(768);

        float[] docVec = provider.generateDocumentEmbedding("Quantum computing uses superposition.");
        float[] queryVec = provider.generateQueryEmbedding("How does quantum computing work?");
        List<float[]> batch = provider.generateDocumentEmbeddings(List.of("chunk one", "chunk two"));

        assertThat(docVec).hasSize(768);
        assertThat(queryVec).hasSize(768);
        assertThat(batch).hasSize(2);
        assertThat(batch.get(0)).hasSize(768);
        assertThat(batch.get(1)).hasSize(768);
    }

    @Test
    @DisplayName("GeminiEmbeddingProvider throws in strict mode when API key is missing")
    void testStrictModeWithoutApiKey() {
        GeminiEmbeddingProvider provider = new GeminiEmbeddingProvider("", "gemini-embedding-001", 768, 30000, 3, true);

        assertThatThrownBy(() -> provider.generateQueryEmbedding("test query"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Gemini API key is not configured");
    }

    @Test
    @DisplayName("GeminiEmbeddingProvider initializes client when API key is provided")
    void testConfigInitialization() {
        GeminiEmbeddingProvider provider = new GeminiEmbeddingProvider("test-key", "gemini-embedding-001", 768, 15000, 2, false);

        assertThat(provider.isAvailable()).isTrue();
        assertThat(provider.getDimension()).isEqualTo(768);
    }
}
