package com.raglab.application.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record GenerativeEvaluationRunResponse(
    UUID runId,
    UUID experimentId,
    String datasetId,
    int datasetVersion,
    String status,
    String retrievalStrategy,
    String llmModel,
    int totalCases,
    int completedCases,
    int failedCases,
    double averageContextRelevance,
    double averageAnswerRelevance,
    double averageFaithfulness,
    double latencyP95Ms,
    Instant startedAt,
    Instant completedAt,
    Map<String, Object> metricsSummary,
    List<CaseEvaluationDetail> caseResults
) {
    public record CaseEvaluationDetail(
        UUID resultId,
        String caseKey,
        String query,
        String groundTruth,
        String generatedResponse,
        List<UUID> retrievedChunkIds,
        double contextRelevance,
        double answerRelevance,
        double faithfulness,
        long executionTimeMs,
        Map<String, Object> metricsBreakdown
    ) {}
}

