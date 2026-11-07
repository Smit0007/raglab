package com.raglab.application.service.evaluation;

import com.raglab.application.dto.CitationResponse;
import com.raglab.application.dto.VectorSearchResult;
import com.raglab.application.service.citation.CitationResolver;
import com.raglab.application.service.citation.CitationVerifier;
import com.raglab.application.service.llm.LlmClient;
import com.raglab.application.service.llm.LlmGenerationRequest;
import com.raglab.application.service.llm.LlmGenerationResponse;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Evaluates whether factual claims in the answer are strictly supported by the retrieved context.
 * Combines CitationVerifier structural claims analysis with LLM entailment verification.
 * Returns a normalized score between 0.0 and 1.0.
 */
@Component
public class FaithfulnessEvaluator {

    private final LlmClient defaultLlmClient;
    private final CitationResolver citationResolver;
    private final CitationVerifier citationVerifier;

    public FaithfulnessEvaluator(
        LlmClient defaultLlmClient,
        CitationResolver citationResolver,
        CitationVerifier citationVerifier
    ) {
        this.defaultLlmClient = defaultLlmClient;
        this.citationResolver = citationResolver;
        this.citationVerifier = citationVerifier;
    }

    public MetricEvaluationResult evaluate(
        String question,
        String answer,
        List<VectorSearchResult> suppliedChunks
    ) {
        return evaluate(question, answer, suppliedChunks, defaultLlmClient);
    }

    public MetricEvaluationResult evaluate(
        String question,
        String answer,
        List<VectorSearchResult> suppliedChunks,
        LlmClient llmClient
    ) {
        if (answer == null || answer.isBlank()) {
            return MetricEvaluationResult.success(
                "faithfulness",
                1.0,
                "Answer is empty; contains no unsupported factual claims.",
                Map.of("emptyAnswer", true)
            );
        }

        if (suppliedChunks == null || suppliedChunks.isEmpty()) {
            // If answer is the insufficient evidence fallback, it is 100% faithful to empty context
            if (answer.contains("do not contain sufficient information to answer")) {
                return MetricEvaluationResult.success(
                    "faithfulness",
                    1.0,
                    "Answer faithfully acknowledged the absence of supporting context.",
                    Map.of("insufficientEvidenceFallback", true)
                );
            }
            // Otherwise, an answer making claims with no context is unfaithful
            return MetricEvaluationResult.success(
                "faithfulness",
                0.0,
                "Context is empty, but answer made factual assertions.",
                Map.of("unsupportedClaims", true)
            );
        }

        // 1. Run deterministic citation verification heuristic
        CitationResolver.ResolutionResult resolution = citationResolver.resolve(answer, suppliedChunks, Map.of());
        CitationVerifier.VerificationReport heuristicReport = citationVerifier.verify(answer, suppliedChunks, resolution);

        // 2. Perform LLM semantic groundedness evaluation
        StringBuilder contextText = new StringBuilder();
        for (int i = 0; i < suppliedChunks.size(); i++) {
            VectorSearchResult chunk = suppliedChunks.get(i);
            contextText.append(String.format("[%d] %s\n", i + 1, chunk.content()));
        }

        String prompt = """
            You are an impartial evaluator assessing the faithfulness and groundedness of a generated answer against reference context.
            
            Reference Context:
            %s
            
            Generated Answer:
            "%s"
            
            Evaluate whether EVERY factual claim in the answer is directly supported by the reference context.
            Rules:
            1. An answer is faithful (score 1.0) if every statement can be inferred directly from the context.
            2. If the answer introduces unsupported facts, outside knowledge, or fabricated statistics not in the context, penalize the score proportionally.
            3. If the answer explicitly states that the context is insufficient, and context indeed lacks information, score 1.0.
            
            Respond STRICTLY in JSON format with two keys:
            {
              "score": <float between 0.0 and 1.0, representing ratio of supported claims to total claims>,
              "rationale": "<concise explanation detailing which claims are supported or unsupported>"
            }
            Do not include any commentary outside the JSON block.
            """.formatted(contextText.toString(), answer);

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
                return MetricEvaluationResult.failure("faithfulness", "LLM Evaluator returned invalid format: " + parsed.errorMessage());
            }

            // Report semantic score as primary, while preserving structural citation details
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("semanticScore", parsed.score());
            details.put("structuralVerifiedRatio", (heuristicReport.totalClaimsWithCitations() > 0)
                ? (double) heuristicReport.verifiedClaims() / heuristicReport.totalClaimsWithCitations() : 1.0);
            details.put("totalClaimsWithCitations", heuristicReport.totalClaimsWithCitations());
            details.put("verifiedClaims", heuristicReport.verifiedClaims());
            details.put("unverifiedClaims", heuristicReport.unverifiedClaims());
            details.put("outOfRangeCitations", heuristicReport.outOfRangeCitations());

            return MetricEvaluationResult.success(
                "faithfulness",
                parsed.score(),
                parsed.rationale(),
                details
            );
        } catch (Exception e) {
            return MetricEvaluationResult.failure("faithfulness", e.getMessage());
        }
    }
}
