package com.raglab.application.service.llm;

public record LlmGenerationRequest(
    String systemPrompt,
    String userPrompt,
    String model,
    Double temperature,
    Integer maxTokens
) {}

