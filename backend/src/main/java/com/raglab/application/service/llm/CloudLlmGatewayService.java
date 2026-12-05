package com.raglab.application.service.llm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Enterprise gateway supporting multiple cloud providers (OpenAI, Anthropic, Gemini, DeepSeek, Ollama)
 * with token usage tracking, configurable provider switching, and circuit breaker fallback.
 */
@Service
public class CloudLlmGatewayService {

    private static final Logger log = LoggerFactory.getLogger(CloudLlmGatewayService.class);

    private final LlmClient defaultClient;
    private volatile CloudLlmProvider activeProvider = CloudLlmProvider.OLLAMA;
    private final Map<CloudLlmProvider, AtomicLong> promptTokenUsage = new ConcurrentHashMap<>();
    private final Map<CloudLlmProvider, AtomicLong> completionTokenUsage = new ConcurrentHashMap<>();
    private final Map<CloudLlmProvider, LlmClient> registeredProviders = new ConcurrentHashMap<>();

    public CloudLlmGatewayService(LlmClient defaultClient, @org.springframework.beans.factory.annotation.Autowired(required = false) GeminiLlmClient geminiLlmClient) {
        this.defaultClient = defaultClient;
        for (CloudLlmProvider p : CloudLlmProvider.values()) {
            promptTokenUsage.put(p, new AtomicLong(0));
            completionTokenUsage.put(p, new AtomicLong(0));
        }
        // Register default local/mock client under OLLAMA
        registerProvider(CloudLlmProvider.OLLAMA, defaultClient);

        // Register Gemini if available
        if (geminiLlmClient != null) {
            registerProvider(CloudLlmProvider.GEMINI, geminiLlmClient);
        }
    }

    public void registerProvider(CloudLlmProvider provider, LlmClient client) {
        registeredProviders.put(provider, client);
    }

    public void setActiveProvider(CloudLlmProvider provider) {
        log.info("Switching active Cloud LLM provider from {} to {}", this.activeProvider, provider);
        this.activeProvider = provider;
    }

    public CloudLlmProvider getActiveProvider() {
        return activeProvider;
    }

    public LlmGenerationResponse generate(LlmGenerationRequest request) {
        return generate(request, ExecutionMode.MOCK);
    }

    public LlmGenerationResponse generate(LlmGenerationRequest request, ExecutionMode mode) {
        CloudLlmProvider targetProvider = resolveTargetProvider(request);
        LlmClient client = registeredProviders.get(targetProvider);

        if (mode == ExecutionMode.REAL) {
            if (client == null || !client.isAvailable()) {
                throw new LlmProviderUnavailableException(
                    "Real LLM inference required (mode=REAL), but active provider " + targetProvider + 
                    " is unavailable. Silent fallback to mock is strictly prohibited."
                );
            }
            if (client instanceof MockLlmClient) {
                throw new LlmProviderUnavailableException(
                    "Real LLM inference required (mode=REAL), but resolved provider client is MockLlmClient. Genuine model required."
                );
            }
            if (client instanceof LlmGateway) {
                // Check if the underlying active engine in LlmGateway is genuine or fallback
                LlmGateway gateway = (LlmGateway) client;
                if (!gateway.isOllamaAvailable()) {
                    throw new LlmProviderUnavailableException(
                        "Real LLM inference required (mode=REAL), but underlying provider is unavailable and would fall back to mock."
                    );
                }
            }
        } else {
            if (client == null || !client.isAvailable()) {
                log.warn("Provider {} is unavailable. Falling back to default provider (OLLAMA).", targetProvider);
                targetProvider = CloudLlmProvider.OLLAMA;
                client = registeredProviders.getOrDefault(targetProvider, defaultClient);
            }
        }

        long start = System.currentTimeMillis();
        LlmGenerationResponse response = client.generate(request);
        long duration = System.currentTimeMillis() - start;

        // Track token usage
        if (response != null) {
            promptTokenUsage.get(targetProvider).addAndGet(response.promptTokens());
            completionTokenUsage.get(targetProvider).addAndGet(response.completionTokens());
        }

        return response;
    }

    private CloudLlmProvider resolveTargetProvider(LlmGenerationRequest request) {
        if (request != null && request.model() != null && !request.model().isBlank()) {
            String model = request.model().trim().toLowerCase();
            if (model.startsWith("gemini")) {
                return CloudLlmProvider.GEMINI;
            }
            if (model.equals("mock") || model.startsWith("llama")) {
                return CloudLlmProvider.OLLAMA;
            }
        }
        return this.activeProvider;
    }

    public long getPromptTokens(CloudLlmProvider provider) {
        return promptTokenUsage.get(provider).get();
    }

    public long getCompletionTokens(CloudLlmProvider provider) {
        return completionTokenUsage.get(provider).get();
    }
}

