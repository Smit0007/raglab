package com.raglab.application.service.llm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * Gateway delegating to active LLM provider (Ollama if available, or deterministic MockLlmClient).
 */
@Component
@Primary
public class LlmGateway implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmGateway.class);

    private final OllamaLlmClient ollamaClient;
    private final MockLlmClient mockClient;

    public LlmGateway(OllamaLlmClient ollamaClient, MockLlmClient mockClient) {
        this.ollamaClient = ollamaClient;
        this.mockClient = mockClient;
    }

    public boolean isOllamaAvailable() {
        return ollamaClient.isAvailable();
    }

    @Override
    public boolean isAvailable() {
        return ollamaClient.isAvailable() || mockClient.isAvailable();
    }

    @Override
    public LlmGenerationResponse generate(LlmGenerationRequest request) {
        if (ollamaClient.isAvailable()) {
            try {
                return ollamaClient.generate(request);
            } catch (Exception e) {
                log.warn("Ollama completion call failed ({}), falling back to deterministic mock client", e.getMessage());
            }
        }
        return mockClient.generate(request);
    }
}

