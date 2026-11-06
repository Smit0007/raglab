package com.raglab.application.service.llm;

public record LlmGenerationResponse(
    String content,
    String model,
    long durationMs,
    int promptTokens,
    int completionTokens
) {}

