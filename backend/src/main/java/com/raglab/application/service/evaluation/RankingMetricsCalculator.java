package com.raglab.application.service.evaluation;

import java.util.*;

/**
 * Standard Information Retrieval & Ranking Metrics Calculator.
 * Implements:
 * - Precision@K
 * - Recall@K
 * - Mean Reciprocal Rank (MRR)
 * - Normalized Discounted Cumulative Gain (nDCG@K)
 * - Latency Percentiles (P50, P95, P99)
 */
public class RankingMetricsCalculator {

    public static double computePrecisionAtK(List<UUID> retrieved, Set<UUID> targets, int k) {
        if (retrieved == null || targets == null || targets.isEmpty() || k <= 0) return 0.0;
        int limit = Math.min(k, retrieved.size());
        if (limit == 0) return 0.0;

        int relevantCount = 0;
        for (int i = 0; i < limit; i++) {
            if (targets.contains(retrieved.get(i))) {
                relevantCount++;
            }
        }
        return (double) relevantCount / (double) limit;
    }

    public static double computeRecallAtK(List<UUID> retrieved, Set<UUID> targets, int k) {
        if (retrieved == null || targets == null || targets.isEmpty() || k <= 0) return 0.0;
        int limit = Math.min(k, retrieved.size());
        int relevantCount = 0;
        for (int i = 0; i < limit; i++) {
            if (targets.contains(retrieved.get(i))) {
                relevantCount++;
            }
        }
        return (double) relevantCount / (double) targets.size();
    }

    public static double computeReciprocalRank(List<UUID> retrieved, Set<UUID> targets) {
        if (retrieved == null || targets == null || targets.isEmpty()) return 0.0;
        for (int i = 0; i < retrieved.size(); i++) {
            if (targets.contains(retrieved.get(i))) {
                return 1.0 / (double) (i + 1);
            }
        }
        return 0.0;
    }

    public static double computeNdcgAtK(List<UUID> retrieved, Set<UUID> targets, int k) {
        if (retrieved == null || targets == null || targets.isEmpty() || k <= 0) return 0.0;
        int limit = Math.min(k, retrieved.size());
        if (limit == 0) return 0.0;

        double dcg = 0.0;
        for (int i = 0; i < limit; i++) {
            if (targets.contains(retrieved.get(i))) {
                dcg += 1.0 / (Math.log(i + 2) / Math.log(2));
            }
        }

        // Ideal DCG
        double idcg = 0.0;
        int idealMatches = Math.min(limit, targets.size());
        for (int i = 0; i < idealMatches; i++) {
            idcg += 1.0 / (Math.log(i + 2) / Math.log(2));
        }

        return idcg > 0.0 ? dcg / idcg : 0.0;
    }

    public record LatencyPercentiles(double p50Ms, double p95Ms, double p99Ms) {}

    public static LatencyPercentiles computeLatencyPercentiles(List<Long> latenciesMs) {
        if (latenciesMs == null || latenciesMs.isEmpty()) {
            return new LatencyPercentiles(0.0, 0.0, 0.0);
        }
        List<Long> sorted = new ArrayList<>(latenciesMs);
        Collections.sort(sorted);
        int n = sorted.size();

        double p50 = sorted.get((int) Math.min(n - 1, Math.floor(n * 0.50)));
        double p95 = sorted.get((int) Math.min(n - 1, Math.floor(n * 0.95)));
        double p99 = sorted.get((int) Math.min(n - 1, Math.floor(n * 0.99)));
        return new LatencyPercentiles(p50, p95, p99);
    }
}

