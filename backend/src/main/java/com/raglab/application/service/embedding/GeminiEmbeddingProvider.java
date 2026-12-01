package com.raglab.application.service.embedding;

import com.google.genai.Client;
import com.google.genai.types.ContentEmbedding;
import com.google.genai.types.EmbedContentConfig;
import com.google.genai.types.EmbedContentResponse;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import com.raglab.application.service.RagRetrievalService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Cloud embedding provider backed by the official Google Gen AI Java SDK.
 * Uses Matryoshka truncation via outputDimensionality (default 768) and L2 normalization
 * for compatibility with pgvector schema and multi-space representations.
 */
@Component
@ConditionalOnProperty(name = "raglab.embedding.provider", havingValue = "gemini", matchIfMissing = true)
public class GeminiEmbeddingProvider implements EmbeddingProvider {

    private static final Logger log = LoggerFactory.getLogger(GeminiEmbeddingProvider.class);
    private static final int MAX_BATCH_SIZE = 100;
    private static final String TASK_RETRIEVAL_DOCUMENT = "RETRIEVAL_DOCUMENT";
    private static final String TASK_RETRIEVAL_QUERY = "RETRIEVAL_QUERY";

    private final String apiKey;
    private final String embeddingModel;
    private final int dimension;
    private final boolean strictMode;
    private final Client client;

    public GeminiEmbeddingProvider(
        @Value("${raglab.gemini.api-key:}") String apiKey,
        @Value("${raglab.gemini.embedding-model:gemini-embedding-001}") String embeddingModel,
        @Value("${raglab.gemini.embedding-dimension:768}") int dimension,
        @Value("${raglab.gemini.timeout-ms:30000}") int timeoutMs,
        @Value("${raglab.gemini.max-retries:3}") int maxRetries,
        @Value("${raglab.gemini.embedding-strict:false}") boolean strictMode
    ) {
        String resolvedKey = (apiKey != null && !apiKey.isBlank())
            ? apiKey.trim()
            : (apiKey == null ? resolveSystemApiKey() : "");
        this.apiKey = resolvedKey;
        this.embeddingModel = embeddingModel;
        this.dimension = dimension > 0 ? dimension : 768;
        this.strictMode = strictMode;

        if (this.apiKey != null && !this.apiKey.isBlank()) {
            this.client = Client.builder()
                .apiKey(this.apiKey)
                .httpOptions(
                    HttpOptions.builder()
                        .timeout(timeoutMs)
                        .retryOptions(
                            HttpRetryOptions.builder()
                                .attempts(maxRetries)
                                .initialDelay(1.0)
                                .maxDelay(10.0)
                                .build()
                        )
                        .build()
                )
                .build();
            log.info("GeminiEmbeddingProvider initialized with model={}, dimension={}", this.embeddingModel, this.dimension);
        } else {
            this.client = null;
            log.warn("GeminiEmbeddingProvider initialized without API key. Falling back to deterministic baseline embeddings.");
        }
    }

    private static String resolveSystemApiKey() {
        try {
            String userEnv = System.getenv("GOOGLE_API_KEY");
            if (userEnv != null && !userEnv.isBlank()) {
                return userEnv.trim();
            }
            String winProp = System.getProperty("GOOGLE_API_KEY");
            if (winProp != null && !winProp.isBlank()) {
                return winProp.trim();
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    public boolean isAvailable() {
        return client != null && apiKey != null && !apiKey.isBlank();
    }

    @Override
    public int getDimension() {
        return dimension;
    }

    @Override
    public float[] generateEmbedding(String text) {
        return embedSingle(text, null);
    }

    @Override
    public float[] generateDocumentEmbedding(String text) {
        return embedSingle(text, TASK_RETRIEVAL_DOCUMENT);
    }

    @Override
    public float[] generateQueryEmbedding(String query) {
        return embedSingle(query, TASK_RETRIEVAL_QUERY);
    }

    @Override
    public List<float[]> generateEmbeddings(List<String> texts) {
        return embedBatch(texts, null);
    }

    @Override
    public List<float[]> generateDocumentEmbeddings(List<String> texts) {
        return embedBatch(texts, TASK_RETRIEVAL_DOCUMENT);
    }

    private float[] embedSingle(String text, String taskType) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Cannot generate embedding for empty text");
        }

        if (!isAvailable()) {
            return handleFallbackOrThrow(text, "Gemini API key is not configured");
        }

        try {
            EmbedContentConfig config = buildConfig(taskType);
            EmbedContentResponse response = client.models.embedContent(embeddingModel, text, config);
            List<ContentEmbedding> embeddings = response.embeddings().orElse(List.of());
            if (!embeddings.isEmpty()) {
                return toNormalizedVector(embeddings.get(0));
            }
            return handleFallbackOrThrow(text, "Gemini embedContent returned empty embeddings list");
        } catch (Exception e) {
            return handleFallbackOrThrow(text, e.getMessage(), e);
        }
    }

    private List<float[]> embedBatch(List<String> texts, String taskType) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        for (String text : texts) {
            if (text == null || text.isBlank()) {
                throw new IllegalArgumentException("Cannot generate embedding for empty text");
            }
        }

        if (!isAvailable()) {
            return fallbackBatch(texts, "Gemini API key is not configured");
        }

        List<float[]> results = new ArrayList<>(texts.size());
        EmbedContentConfig config = buildConfig(taskType);

        for (int start = 0; start < texts.size(); start += MAX_BATCH_SIZE) {
            List<String> batch = texts.subList(start, Math.min(start + MAX_BATCH_SIZE, texts.size()));
            try {
                EmbedContentResponse response = client.models.embedContent(embeddingModel, batch, config);
                List<ContentEmbedding> embeddings = response.embeddings().orElse(List.of());
                if (embeddings.size() == batch.size()) {
                    for (ContentEmbedding ce : embeddings) {
                        results.add(toNormalizedVector(ce));
                    }
                    continue;
                }
                log.warn("Gemini batch embedContent returned {} vectors for {} inputs; falling back per item.",
                    embeddings.size(), batch.size());
            } catch (Exception e) {
                if (strictMode) {
                    throw new IllegalStateException("Gemini batch embedding failed: " + e.getMessage(), e);
                }
                log.warn("Gemini batch embedding failed ({}); falling back per item.", e.getMessage());
            }

            for (String item : batch) {
                results.add(embedSingle(item, taskType));
            }
        }

        return results;
    }

    private EmbedContentConfig buildConfig(String taskType) {
        EmbedContentConfig.Builder builder = EmbedContentConfig.builder()
            .outputDimensionality(dimension);
        if (taskType != null && !taskType.isBlank()) {
            builder.taskType(taskType);
        }
        return builder.build();
    }

    private float[] toNormalizedVector(ContentEmbedding embedding) {
        List<Float> values = embedding.values()
            .orElseThrow(() -> new IllegalStateException("Gemini ContentEmbedding contained no values"));
        if (values.size() != dimension) {
            throw new IllegalStateException(
                "Gemini embedding dimension mismatch: expected " + dimension + ", got " + values.size()
            );
        }

        float[] vector = new float[dimension];
        double normSq = 0.0;
        for (int i = 0; i < dimension; i++) {
            float v = values.get(i);
            vector[i] = v;
            normSq += (double) v * v;
        }
        if (normSq > 0.0) {
            float norm = (float) Math.sqrt(normSq);
            for (int i = 0; i < dimension; i++) {
                vector[i] /= norm;
            }
        }
        return vector;
    }

    private List<float[]> fallbackBatch(List<String> texts, String reason) {
        List<float[]> fallback = new ArrayList<>(texts.size());
        for (String text : texts) {
            fallback.add(handleFallbackOrThrow(text, reason));
        }
        return fallback;
    }

    private float[] handleFallbackOrThrow(String text, String reason) {
        return handleFallbackOrThrow(text, reason, null);
    }

    private float[] handleFallbackOrThrow(String text, String reason, Throwable cause) {
        if (strictMode) {
            throw new IllegalStateException("Gemini embedding failed: " + reason, cause);
        }
        log.warn("Gemini embedding unavailable ({}). Falling back to deterministic {}-dim baseline projection.",
            reason, dimension);
        return RagRetrievalService.generatePseudoEmbedding(text, dimension);
    }
}
