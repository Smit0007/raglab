package com.raglab.application.service.retrieval;

import com.raglab.application.dto.RetrievalQueryRequest;
import com.raglab.application.service.llm.LlmClient;
import com.raglab.application.service.llm.LlmGenerationRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Phase 18: Advanced Query Transformation Engine.
 * Supports:
 * 1. HyDE (Hypothetical Document Embeddings): Generates a hypothetical response/document
 *    to align query vocabulary into document embedding space.
 * 2. Multi-Query Expansion: Deconstructs ambiguous or complex user questions into multiple
 *    sub-perspectives for parallel/fused retrieval.
 * 3. Step-Back Prompting: Derives high-level conceptual/foundational queries from specific questions.
 */
@Service
public class QueryTransformationService {

    private static final Logger log = LoggerFactory.getLogger(QueryTransformationService.class);
    private static final Pattern NUMBERED_LINE_PATTERN = Pattern.compile("^\\s*(\\d+[.)]|[-*])\\s*(.*)$");

    private final LlmClient llmClient;

    public QueryTransformationService(LlmClient llmClient) {
        this.llmClient = llmClient;
    }

    /**
     * Generates a hypothetical document using HyDE for a given user query.
     */
    public String generateHypotheticalDocument(String query, String model) {
        if (query == null || query.isBlank()) {
            return query;
        }

        String prompt = "You are an AI assisting in hypothetical document generation for dense vector search.\n"
            + "Given the user question below, write a detailed, factual passage that directly answers it.\n"
            + "Do not include conversational preamble. Output only the hypothetical document passage.\n\n"
            + "Question: " + query.trim();

        try {
            var response = llmClient.generate(new LlmGenerationRequest(
                "You are an AI assisting in hypothetical document generation for dense vector search.",
                prompt,
                model != null ? model : "mock",
                0.2,
                1024
            ));
            String answer = response.content();
            if (answer != null && !answer.isBlank()) {
                log.debug("Generated HyDE hypothetical passage for query: {}", query);
                return answer.trim();
            }
        } catch (Exception e) {
            log.warn("HyDE generation failed for query '{}', falling back to raw query: {}", query, e.getMessage());
        }
        return query;
    }

    /**
     * Expands a query into multiple perspective queries for multi-query retrieval.
     */
    public List<String> expandMultiQuery(String query, String model, int numVariations) {
        List<String> queries = new ArrayList<>();
        if (query == null || query.isBlank()) {
            return queries;
        }
        queries.add(query.trim()); // Always include original query

        int count = Math.max(1, Math.min(numVariations, 5));
        String prompt = "You are an AI research assistant. Given the following user question, generate " + count
            + " diverse alternative queries or sub-questions that capture different angles, synonyms, and aspects.\n"
            + "Output each query on a new line. Do not include introductory text or numbers.\n\n"
            + "User Question: " + query.trim();

        try {
            var response = llmClient.generate(new LlmGenerationRequest(
                "You are an AI research assistant.",
                prompt,
                model != null ? model : "mock",
                0.4,
                1024
            ));
            String answer = response.content();
            if (answer != null && !answer.isBlank()) {
                String[] lines = answer.split("\\r?\\n");
                for (String line : lines) {
                    String clean = line.trim();
                    var matcher = NUMBERED_LINE_PATTERN.matcher(clean);
                    if (matcher.matches()) {
                        clean = matcher.group(2).trim();
                    }
                    if (!clean.isBlank() && !queries.contains(clean)) {
                        queries.add(clean);
                    }
                    if (queries.size() >= count + 1) {
                        break;
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Multi-query expansion failed for query '{}', using original only: {}", query, e.getMessage());
        }

        return queries;
    }

    /**
     * Generates a step-back abstraction query to retrieve foundational context.
     */
    public String generateStepBackQuery(String query, String model) {
        if (query == null || query.isBlank()) {
            return query;
        }

        String prompt = "You are an expert at step-back prompting. Given the specific user question, identify the higher-level\n"
            + "underlying concept, principle, or domain question that must be understood to solve it.\n"
            + "Output only the single higher-level conceptual query.\n\n"
            + "Question: " + query.trim();

        try {
            var response = llmClient.generate(new LlmGenerationRequest(
                "You are an expert at step-back prompting.",
                prompt,
                model != null ? model : "mock",
                0.1,
                256
            ));
            String answer = response.content();
            if (answer != null && !answer.isBlank()) {
                return answer.trim();
            }
        } catch (Exception e) {
            log.warn("Step-back query generation failed, falling back to original query: {}", e.getMessage());
        }
        return query;
    }
}
