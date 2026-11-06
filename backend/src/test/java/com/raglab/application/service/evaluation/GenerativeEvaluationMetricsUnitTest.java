package com.raglab.application.service.evaluation;

import com.raglab.application.dto.CitationResponse;
import com.raglab.application.dto.VectorSearchResult;
import com.raglab.application.service.citation.CitationResolver;
import com.raglab.application.service.citation.CitationVerifier;
import com.raglab.application.service.llm.LlmClient;
import com.raglab.application.service.llm.LlmGenerationRequest;
import com.raglab.application.service.llm.LlmGenerationResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class GenerativeEvaluationMetricsUnitTest {

    static class DeterministicLlmClient implements LlmClient {
        private final String cannedResponse;
        private final boolean throwError;

        DeterministicLlmClient(String cannedResponse) {
            this.cannedResponse = cannedResponse;
            this.throwError = false;
        }

        DeterministicLlmClient(boolean throwError) {
            this.cannedResponse = "";
            this.throwError = throwError;
        }

        @Override
        public LlmGenerationResponse generate(LlmGenerationRequest request) {
            if (throwError) {
                throw new RuntimeException("Model timeout or network failure");
            }
            return new LlmGenerationResponse(cannedResponse, "mock-evaluator", 50L, 10, 20);
        }

        @Override
        public boolean isAvailable() {
            return !throwError;
        }
    }

    @Test
    @DisplayName("ContextRelevanceEvaluator: handles empty context explicitly")
    void testContextRelevanceEmptyContext() {
        ContextRelevanceEvaluator evaluator = new ContextRelevanceEvaluator(new DeterministicLlmClient("{}"));
        MetricEvaluationResult res = evaluator.evaluate("What is Raft?", List.of());
        assertTrue(res.success());
        assertEquals(0.0, res.score());
        assertTrue(res.rationale().contains("No context was retrieved"));
    }

    @Test
    @DisplayName("ContextRelevanceEvaluator: parses valid score and rationale from LLM")
    void testContextRelevanceValid() {
        String json = "{\"score\": 0.95, \"rationale\": \"Retrieved chunks explain Raft consensus in detail.\"}";
        ContextRelevanceEvaluator evaluator = new ContextRelevanceEvaluator(new DeterministicLlmClient(json));

        VectorSearchResult chunk = new VectorSearchResult(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            0, "Raft is a consensus algorithm.", 6, Map.of(), 0.9
        );

        MetricEvaluationResult res = evaluator.evaluate("What is Raft?", List.of(chunk));
        assertTrue(res.success());
        assertEquals(0.95, res.score(), 0.001);
        assertEquals("Retrieved chunks explain Raft consensus in detail.", res.rationale());
    }

    @Test
    @DisplayName("AnswerRelevanceEvaluator: detects empty answer and insufficient evidence fallback")
    void testAnswerRelevanceEdgeCases() {
        AnswerRelevanceEvaluator evaluator = new AnswerRelevanceEvaluator(new DeterministicLlmClient("{}"));

        // Empty answer
        MetricEvaluationResult emptyRes = evaluator.evaluate("Question?", "", "Truth");
        assertTrue(emptyRes.success());
        assertEquals(0.0, emptyRes.score());

        // Insufficient evidence fallback
        MetricEvaluationResult fallbackRes = evaluator.evaluate(
            "What is the population of Atlantis?",
            "The provided documents do not contain sufficient information to answer this question.",
            "Information is insufficient"
        );
        assertTrue(fallbackRes.success());
        assertEquals(1.0, fallbackRes.score());
    }

    @Test
    @DisplayName("FaithfulnessEvaluator: handles empty context and unfaithful assertions")
    void testFaithfulnessEmptyContext() {
        CitationResolver resolver = new CitationResolver();
        CitationVerifier verifier = new CitationVerifier();
        FaithfulnessEvaluator evaluator = new FaithfulnessEvaluator(new DeterministicLlmClient("{}"), resolver, verifier);

        // Factual assertions with no context -> score 0.0
        MetricEvaluationResult unfaithful = evaluator.evaluate("Query", "The Earth is round.", List.of());
        assertTrue(unfaithful.success());
        assertEquals(0.0, unfaithful.score());
        assertTrue(unfaithful.rationale().contains("Context is empty"));

        // Insufficient evidence fallback with no context -> score 1.0 (truthful)
        MetricEvaluationResult faithfulFallback = evaluator.evaluate(
            "Query",
            "The provided documents do not contain sufficient information to answer this question.",
            List.of()
        );
        assertTrue(faithfulFallback.success());
        assertEquals(1.0, faithfulFallback.score());
    }

    @Test
    @DisplayName("Evaluator failure: reports failure metric cleanly without throwing")
    void testEvaluatorExceptionHandling() {
        ContextRelevanceEvaluator evaluator = new ContextRelevanceEvaluator(new DeterministicLlmClient(true));
        VectorSearchResult chunk = new VectorSearchResult(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            0, "Text", 1, Map.of(), 0.8
        );
        MetricEvaluationResult res = evaluator.evaluate("Query", List.of(chunk));
        assertFalse(res.success());
        assertEquals(0.0, res.score());
        assertTrue(res.rationale().contains("Evaluator failure"));
    }
}
