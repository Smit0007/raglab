package com.raglab.application.service.evaluation;

import com.raglab.application.service.llm.LlmClient;
import com.raglab.application.service.llm.LlmGenerationRequest;
import com.raglab.application.service.llm.LlmGenerationResponse;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Evaluates whether the generated answer directly and accurately addresses the user's question,
 * without digressing into irrelevant details or evading the question.
 * Returns a normalized score between 0.0 and 1.0.
 */
@Component
public class AnswerRelevanceEvaluator {

    private final LlmClient defaultLlmClient;

    public AnswerRelevanceEvaluator(LlmClient defaultLlmClient) {
        this.defaultLlmClient = defaultLlmClient;
    }

    public MetricEvaluationResult evaluate(String question, String answer, String groundTruth) {
        return evaluate(question, answer, groundTruth, defaultLlmClient);
    }

    public MetricEvaluationResult evaluate(String question, String answer, String groundTruth, LlmClient llmClient) {
        if (question == null || question.isBlank()) {
            return MetricEvaluationResult.failure("answer_relevance", "Question is empty or null");
        }

        if (answer == null || answer.isBlank()) {
            return MetricEvaluationResult.success(
                "answer_relevance",
                0.0,
                "The generated answer is empty.",
                Map.of("emptyAnswer", true)
            );
        }

        // Canonical insufficient evidence detection
        if (answer.contains("do not contain sufficient information to answer")) {
            // If ground truth is provided and states no answer exists, this is relevant, otherwise score low
            double score = (groundTruth != null && groundTruth.toLowerCase().contains("insufficient")) ? 1.0 : 0.0;
            return MetricEvaluationResult.success(
                "answer_relevance",
                score,
                "Answer accurately indicates lack of evidence in retrieved context.",
                Map.of("insufficientEvidenceFallback", true)
            );
        }

        String groundTruthClause = (groundTruth != null && !groundTruth.isBlank())
            ? "\nReference Ground Truth Answer:\n\"" + groundTruth + "\"\n"
            : "";

        String prompt = """
            You are an impartial evaluator assessing the relevance and completeness of a generated answer with respect to a user question.
            
            Question:
            "%s"
            
            Generated Answer:
            "%s"
            %s
            Evaluate how directly and appropriately the answer resolves the question.
            Consider:
            1. Does the answer directly answer what was asked without dodging?
            2. Is the answer focused and on-topic, avoiding superfluous or unrelated padding?
            3. Do not treat verbosity or length as a substitute for relevance.
            
            Respond STRICTLY in JSON format with two keys:
            {
              "score": <float between 0.0 and 1.0, where 1.0 means perfectly addresses the question, 0.0 means completely irrelevant or evasive>,
              "rationale": "<concise explanation of relevance score>"
            }
            Do not include any additional commentary outside the JSON block.
            """.formatted(question, answer, groundTruthClause);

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
                return MetricEvaluationResult.failure("answer_relevance", parsed.errorMessage());
            }

            return MetricEvaluationResult.success(
                "answer_relevance",
                parsed.score(),
                parsed.rationale(),
                Map.of("evaluatorModel", response.model() != null ? response.model() : "default")
            );
        } catch (Exception e) {
            return MetricEvaluationResult.failure("answer_relevance", e.getMessage());
        }
    }
}
