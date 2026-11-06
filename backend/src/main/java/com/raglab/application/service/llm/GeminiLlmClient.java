package com.raglab.application.service.llm;

import com.google.genai.Client;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import com.google.genai.types.Part;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Real LLM inference provider for Google Gemini using the official Google Gen AI Java SDK.
 * Compatible with existing LlmClient interface and CloudLlmGatewayService.
 */
@Component
public class GeminiLlmClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiLlmClient.class);

    private final String apiKey;
    private final String defaultModel;
    private final double defaultTemperature;
    private final int defaultMaxOutputTokens;
    private final int timeoutMs;
    private final int maxRetries;
    private final Client client;

    public GeminiLlmClient(
        @Value("${raglab.gemini.api-key:}") String apiKey,
        @Value("${raglab.gemini.model:gemini-3.5-flash-lite}") String defaultModel,
        @Value("${raglab.gemini.temperature:0.0}") double defaultTemperature,
        @Value("${raglab.gemini.max-output-tokens:1024}") int defaultMaxOutputTokens,
        @Value("${raglab.gemini.timeout-ms:30000}") int timeoutMs,
        @Value("${raglab.gemini.max-retries:3}") int maxRetries
    ) {
        String resolvedKey = (apiKey != null && !apiKey.isBlank()) ? apiKey : (apiKey == null ? resolveSystemApiKey() : "");
        this.apiKey = resolvedKey;
        this.defaultModel = defaultModel;
        this.defaultTemperature = defaultTemperature;
        this.defaultMaxOutputTokens = defaultMaxOutputTokens;
        this.timeoutMs = timeoutMs;
        this.maxRetries = maxRetries;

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
            log.info("GeminiLlmClient initialized with model: {}, timeout: {}ms, maxRetries: {}",
                this.defaultModel, timeoutMs, maxRetries);
        } else {
            this.client = null;
            log.warn("GeminiLlmClient initialized without API key. Gemini will be marked unavailable.");
        }
    }

    private static String resolveSystemApiKey() {
        try {
            String userEnv = System.getenv("GOOGLE_API_KEY");
            if (userEnv != null && !userEnv.isBlank()) {
                return userEnv;
            }
            // For Windows registry/environment lookup if launched in child process without exported env
            String winUser = System.getProperty("GOOGLE_API_KEY");
            if (winUser != null && !winUser.isBlank()) {
                return winUser;
            }
        } catch (Exception ignored) {}
        return "";
    }

    @Override
    public boolean isAvailable() {
        return client != null && apiKey != null && !apiKey.isBlank();
    }

    @Override
    public LlmGenerationResponse generate(LlmGenerationRequest request) {
        if (!isAvailable()) {
            throw new LlmProviderUnavailableException("Gemini LLM inference requested, but GOOGLE_API_KEY is not configured.");
        }

        long start = System.currentTimeMillis();
        String selectedModel = (request.model() != null && !request.model().isBlank() && !request.model().equalsIgnoreCase("llama3.2"))
            ? request.model()
            : defaultModel;

        float temperature = (request.temperature() != null)
            ? request.temperature().floatValue()
            : (float) defaultTemperature;

        int maxTokens = (request.maxTokens() != null && request.maxTokens() > 0)
            ? request.maxTokens()
            : defaultMaxOutputTokens;

        try {
            GenerateContentConfig.Builder configBuilder = GenerateContentConfig.builder()
                .temperature(temperature)
                .maxOutputTokens(maxTokens);

            if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
                configBuilder.systemInstruction(
                    Content.builder()
                        .parts(java.util.List.of(Part.fromText(request.systemPrompt())))
                        .build()
                );
            }

            GenerateContentResponse response = client.models.generateContent(
                selectedModel,
                request.userPrompt(),
                configBuilder.build()
            );

            long duration = System.currentTimeMillis() - start;
            String text = (response != null && response.text() != null) ? response.text().trim() : "";

            int promptTokens = 0;
            int completionTokens = 0;
            if (response != null && response.usageMetadata() != null && response.usageMetadata().isPresent()) {
                var usage = response.usageMetadata().get();
                promptTokens = usage.promptTokenCount().orElse(0);
                completionTokens = usage.candidatesTokenCount().orElse(0);
            } else {
                promptTokens = (request.userPrompt() != null) ? request.userPrompt().split("\\s+").length : 0;
                completionTokens = text.split("\\s+").length;
            }

            return new LlmGenerationResponse(
                text,
                selectedModel,
                duration,
                promptTokens,
                completionTokens
            );
        } catch (Exception e) {
            log.error("Gemini generation call failed for model {}: {}", selectedModel, e.getMessage());
            throw new RuntimeException("Gemini generation failed: " + e.getMessage(), e);
        }
    }

    public String getDefaultModel() {
        return defaultModel;
    }
}

