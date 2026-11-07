package com.raglab.application.service.evaluation;

import java.util.Map;

/**
 * Result of an evaluation metric assessment.
 */
public record MetricEvaluationResult(
    String metricName,
    double score,
    String rationale,
    boolean success,
    Map<String, Object> details
) {
    public MetricEvaluationResult {
        if (score < 0.0) score = 0.0;
        if (score > 1.0) score = 1.0;
        if (rationale == null) rationale = "";
        if (details == null) details = Map.of();
    }

    public static MetricEvaluationResult success(String metricName, double score, String rationale, Map<String, Object> details) {
        return new MetricEvaluationResult(metricName, score, rationale, true, details);
    }

    public static MetricEvaluationResult failure(String metricName, String errorRationale) {
        return new MetricEvaluationResult(metricName, 0.0, "Evaluator failure: " + errorRationale, false, Map.of("error", errorRationale));
    }
}

