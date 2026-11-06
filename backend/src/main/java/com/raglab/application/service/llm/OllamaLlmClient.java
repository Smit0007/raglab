package com.raglab.application.service.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

@Component
public class OllamaLlmClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(OllamaLlmClient.class);

    private final String baseUrl;
    private final String defaultModel;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public OllamaLlmClient(
        @Value("${raglab.ollama.base-url:http://localhost:11434}") String baseUrl,
        @Value("${raglab.ollama.completion-model:llama3:8b}") String defaultModel,
        ObjectMapper objectMapper
    ) {
        this.baseUrl = baseUrl;
        this.defaultModel = defaultModel;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();
    }

    @Override
    public boolean isAvailable() {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/tags"))
                .timeout(Duration.ofSeconds(2))
                .GET()
                .build();
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            return response.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public LlmGenerationResponse generate(LlmGenerationRequest request) {
        long start = System.currentTimeMillis();
        String selectedModel = (request.model() != null && !request.model().isBlank())
            ? request.model()
            : defaultModel;

        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("model", selectedModel);
            payload.put("system", request.systemPrompt());
            payload.put("prompt", request.userPrompt());
            payload.put("stream", false);

            Map<String, Object> options = new HashMap<>();
            if (request.temperature() != null) {
                options.put("temperature", request.temperature());
            }
            if (request.maxTokens() != null) {
                options.put("num_predict", request.maxTokens());
            }
            if (!options.isEmpty()) {
                payload.put("options", options);
            }

            String bodyJson = objectMapper.writeValueAsString(payload);

            HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/generate"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(60))
                .POST(HttpRequest.BodyPublishers.ofString(bodyJson))
                .build();

            HttpResponse<String> httpResponse = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());

            if (httpResponse.statusCode() != 200) {
                throw new RuntimeException("Ollama API failed with status " + httpResponse.statusCode() + ": " + httpResponse.body());
            }

            JsonNode root = objectMapper.readTree(httpResponse.body());
            String text = root.path("response").asText("");
            int promptTokens = root.path("prompt_eval_count").asInt(0);
            int completionTokens = root.path("eval_count").asInt(0);
            long durationMs = System.currentTimeMillis() - start;

            return new LlmGenerationResponse(
                text,
                selectedModel,
                durationMs,
                promptTokens,
                completionTokens
            );
        } catch (Exception e) {
            log.error("Failed to execute LLM completion with Ollama: {}", e.getMessage());
            throw new RuntimeException("LLM generation error: " + e.getMessage(), e);
        }
    }
}

