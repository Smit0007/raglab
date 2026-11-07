package com.raglab.application.service.evaluation;

import com.raglab.application.dto.VectorSearchResult;
import com.raglab.application.service.llm.LlmClient;
import com.raglab.application.service.llm.LlmGenerationRequest;
import com.raglab.application.service.llm.LlmGenerationResponse;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Evaluates whether retrieved document context contains the information needed to answer the question.
 * Returns a normalized score between 0.0 and 1.0.
 */
@Component
public class ContextRelevanceEvaluator {

    private final LlmClient defaultLlmClient;

    public ContextRelevanceEvaluator(LlmClient defaultLlmClient) {
        this.defaultLlmClient = defaultLlmClient;
    }

    public MetricEvaluationResult evaluate(String question, List<VectorSearchResult> retrievedChunks) {
        return evaluate(question, retrievedChunks, defaultLlmClient);
    }

    public MetricEvaluationResult evaluate(String question, List<VectorSearchResult> retrievedChunks, LlmClient llmClient) {
        if (question == null || question.isBlank()) {
            return MetricEvaluationResult.failure("context_relevance", "Question is empty or null");
        }

        if (retrievedChunks == null || retrievedChunks.isEmpty()) {
            return MetricEvaluationResult.success(
                "context_relevance",
                0.0,
                "No context was retrieved for this question.",
                Map.of("candidateCount", 0)
            );
        }

        StringBuilder contextBuilder = new StringBuilder();
        for (int i = 0; i < retrievedChunks.size(); i++) {
            VectorSearchResult chunk = retrievedChunks.get(i);
            contextBuilder.append(String.format("Chunk [%d]: %s\n", i + 1, chunk.content()));
        }

        String prompt = """
            You are an impartial evaluator assessing the relevance of retrieved document passages to a user question.
            
            Question:
            "%s"
            
            Retrieved Context:
            %s
            
            Evaluate how relevant and useful the retrieved context is for answering the question.
            Consider:
            1. Does the context contain the specific facts, entities, and answers sought by the question?
            2. Is the context diluted with irrelevant noise or off-topic information?
            
            Respond STRICTLY in JSON format with two keys:
            {
              "score": <float between 0.0 and 1.0, where 1.0 means highly relevant and sufficient, 0.0 means completely irrelevant>,
              "rationale": "<concise explanation of relevance judgment>"
            }
            Do not include any additional commentary outside the JSON block.
            """.formatted(question, contextBuilder.toString());

        try {
            LlmClient activeClient = (llmClient != null) ? llmClient : defaultLlmClient;
            LlmGenerationResponse response = activeClient.generate(new LlmGenerationRequest(
                "You are an impartial RAG evaluation judge. You only output valid JSON with score and rationale.",
                prompt,
                "evaluator-model",
                0.0,
                512
            ));
            EvaluatorResponseParser.ParsedEvaluation parsed = EvaluatorResponseParser.parse(response.content());
            if (!parsed.valid()) {
                return MetricEvaluationResult.failure("context_relevance", parsed.errorMessage());
            }

            return MetricEvaluationResult.success(
                "context_relevance",
                parsed.score(),
                parsed.rationale(),
                Map.of(
                    "candidateCount", retrievedChunks.size(),
                    "evaluatorModel", response.model() != null ? response.model() : "default"
                )
            );
        } catch (Exception e) {
            return MetricEvaluationResult.failure("context_relevance", e.getMessage());
        }
    }
}
