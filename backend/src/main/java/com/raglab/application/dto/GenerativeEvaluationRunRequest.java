package com.raglab.application.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record GenerativeEvaluationRunRequest(
    String datasetId,
    Integer datasetVersion,
    String retrievalStrategy,
    String llmModel,
    Integer topK,
    Boolean allowMockEvaluator,
    List<GoldenCaseInput> customCases
) {
    public record GoldenCaseInput(
        String caseKey,
        String question,
        String groundTruth,
        List<UUID> expectedChunkIds,
        Map<String, Object> metadata
    ) {}

    public GenerativeEvaluationRunRequest {
        if (datasetId == null || datasetId.isBlank()) {
            datasetId = "golden_qa_v1";
        }
        if (datasetVersion == null || datasetVersion <= 0) {
            datasetVersion = 1;
        }
        if (retrievalStrategy == null || retrievalStrategy.isBlank()) {
            retrievalStrategy = "HYBRID_RRF";
        }
        if (llmModel == null || llmModel.isBlank()) {
            llmModel = "llama3:8b";
        }
        if (topK == null || topK <= 0) {
            topK = 5;
        }
        if (allowMockEvaluator == null) {
            allowMockEvaluator = false;
        }
    }
}

