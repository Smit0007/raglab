package com.raglab.application.service.llm;

import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Deterministic mock LLM client for tests and offline development environments.
 */
@Component
public class MockLlmClient implements LlmClient {

    private boolean available = true;
    private Function<LlmGenerationRequest, String> responseGenerator = null;
    private final Map<String, String> cannedResponses = new ConcurrentHashMap<>();

    public void setAvailable(boolean available) {
        this.available = available;
    }

    public void setResponseGenerator(Function<LlmGenerationRequest, String> generator) {
        this.responseGenerator = generator;
    }

    public void addCannedResponse(String querySubstring, String response) {
        this.cannedResponses.put(querySubstring.toLowerCase(), response);
    }

    public void reset() {
        this.available = true;
        this.responseGenerator = null;
        this.cannedResponses.clear();
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    @Override
    public LlmGenerationResponse generate(LlmGenerationRequest request) {
        if (!available) {
            throw new IllegalStateException("Mock LLM client is currently simulated as unavailable");
        }

        String userPrompt = request.userPrompt() != null ? request.userPrompt() : "";

        if (responseGenerator != null) {
            String generated = responseGenerator.apply(request);
            return new LlmGenerationResponse(
                generated,
                request.model() != null ? request.model() : "mock-llm-v1",
                5L,
                userPrompt.split("\\s+").length,
                generated.split("\\s+").length
            );
        }

        for (Map.Entry<String, String> entry : cannedResponses.entrySet()) {
            if (userPrompt.toLowerCase().contains(entry.getKey())) {
                return new LlmGenerationResponse(
                    entry.getValue(),
                    request.model() != null ? request.model() : "mock-llm-v1",
                    5L,
                    userPrompt.split("\\s+").length,
                    entry.getValue().split("\\s+").length
                );
            }
        }

        // Default deterministic behavior: synthesize grounded answer referencing the first chunk content with citation [1]
        String defaultAnswer;
        if (userPrompt.contains("--- [Chunk 1] ---")) {
            // Extract the first chunk's text snippet to make the mock response grounded in the actual retrieved chunk
            String chunkHeader = "--- [Chunk 1] ---\n";
            int startIdx = userPrompt.indexOf(chunkHeader) + chunkHeader.length();
            int endIdx = userPrompt.indexOf("--- [Chunk 2] ---");
            if (endIdx == -1) {
                endIdx = userPrompt.indexOf("User Question:");
            }
            String chunkText = (endIdx > startIdx) ? userPrompt.substring(startIdx, endIdx).trim() : "Retrieved knowledge base content";
            // Extract the first sentence of the chunk if possible
            String firstSentence = chunkText.split("\\.\\s*")[0].trim();
            defaultAnswer = firstSentence + " [1].";
        } else if (userPrompt.contains("Passage [") && userPrompt.contains("Matryoshka")) {
            // Lost-in-the-Middle context extraction for mock/offline testing
            defaultAnswer = "The proprietary Matryoshka dimension target configuration is exactly 256 dimensions.";
        } else {
            defaultAnswer = GroundedPromptAssembler.INSUFFICIENT_EVIDENCE_PHRASE;
        }

        return new LlmGenerationResponse(
            defaultAnswer,
            request.model() != null ? request.model() : "mock-llm-v1",
            5L,
            userPrompt.split("\\s+").length,
            defaultAnswer.split("\\s+").length
        );
    }
}
