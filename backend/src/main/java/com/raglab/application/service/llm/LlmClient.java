package com.raglab.application.service.llm;

public interface LlmClient {

    /**
     * Executes synchronous grounded answer generation.
     */
    LlmGenerationResponse generate(LlmGenerationRequest request);

    /**
     * Whether the LLM client backend is currently reachable / active.
     */
    boolean isAvailable();
}

