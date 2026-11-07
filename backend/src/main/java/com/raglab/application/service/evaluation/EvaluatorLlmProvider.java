package com.raglab.application.service.evaluation;

import com.raglab.application.service.llm.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Evaluator-specific LLM provider resolver.
 * Enforces that normal evaluation cannot silently fall back to mock evaluators.
 * Mock evaluation is disabled by default and requires explicit opt-in (via request or configuration).
 */
@Component
public class EvaluatorLlmProvider {

    private static final Logger log = LoggerFactory.getLogger(EvaluatorLlmProvider.class);

    private final OllamaLlmClient ollamaClient;
    private final MockLlmClient mockClient;
    private final boolean defaultAllowMock;

    public EvaluatorLlmProvider(
        OllamaLlmClient ollamaClient,
        MockLlmClient mockClient,
        @Value("${raglab.evaluation.allow-mock:false}") boolean defaultAllowMock
    ) {
        this.ollamaClient = ollamaClient;
        this.mockClient = mockClient;
        this.defaultAllowMock = defaultAllowMock;
    }

    public record EvaluatorClientSelection(
        LlmClient client,
        String providerName,
        boolean isMock
    ) {}

    public EvaluatorClientSelection resolveClient(Boolean requestAllowMock) {
        boolean allowMock = (requestAllowMock != null) ? requestAllowMock : defaultAllowMock;

        if (ollamaClient.isAvailable()) {
            return new EvaluatorClientSelection(ollamaClient, "ollama", false);
        }

        if (allowMock) {
            log.warn("Ollama is unavailable. Mock evaluation is explicitly enabled; proceeding with mock evaluator.");
            return new EvaluatorClientSelection(mockClient, "mock", true);
        }

        throw new IllegalStateException(
            "Evaluation failed: Ollama evaluator is unavailable at configured endpoint, and mock evaluation is disabled (allowMock=false). " +
            "Ensure Ollama is running or explicitly enable allowMock in the evaluation request."
        );
    }
}

