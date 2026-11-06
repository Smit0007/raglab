package com.raglab.application.service.evaluation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

public class RankingMetricsCalculatorTest {

    @Test
    @DisplayName("Verify Precision@K and Recall@K calculations")
    void testPrecisionAndRecall() {
        UUID doc1 = UUID.randomUUID();
        UUID doc2 = UUID.randomUUID();
        UUID doc3 = UUID.randomUUID();
        UUID doc4 = UUID.randomUUID();

        List<UUID> retrieved = List.of(doc1, doc2, doc3, doc4);
        Set<UUID> targets = Set.of(doc1, doc3);

        // At k=2: retrieved are [doc1, doc2]. doc1 matches. Precision = 1/2 = 0.5. Recall = 1/2 = 0.5
        double pAt2 = RankingMetricsCalculator.computePrecisionAtK(retrieved, targets, 2);
        double rAt2 = RankingMetricsCalculator.computeRecallAtK(retrieved, targets, 2);
        assertThat(pAt2).isEqualTo(0.5);
        assertThat(rAt2).isEqualTo(0.5);

        // At k=3: retrieved are [doc1, doc2, doc3]. doc1 & doc3 match. Precision = 2/3 = ~0.666, Recall = 2/2 = 1.0
        double pAt3 = RankingMetricsCalculator.computePrecisionAtK(retrieved, targets, 3);
        double rAt3 = RankingMetricsCalculator.computeRecallAtK(retrieved, targets, 3);
        assertThat(pAt3).isCloseTo(0.6666, within(0.001));
        assertThat(rAt3).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Verify Reciprocal Rank (MRR) computation")
    void testReciprocalRank() {
        UUID docA = UUID.randomUUID();
        UUID docB = UUID.randomUUID();
        UUID docC = UUID.randomUUID();

        // Target at rank 1 -> RR = 1.0
        assertThat(RankingMetricsCalculator.computeReciprocalRank(List.of(docA, docB), Set.of(docA))).isEqualTo(1.0);

        // Target at rank 2 -> RR = 0.5
        assertThat(RankingMetricsCalculator.computeReciprocalRank(List.of(docA, docB), Set.of(docB))).isEqualTo(0.5);

        // Target at rank 3 -> RR = 1/3
        assertThat(RankingMetricsCalculator.computeReciprocalRank(List.of(docA, docB, docC), Set.of(docC))).isCloseTo(0.3333, within(0.001));

        // No targets retrieved -> RR = 0.0
        assertThat(RankingMetricsCalculator.computeReciprocalRank(List.of(docA), Set.of(docB))).isEqualTo(0.0);
    }

    @Test
    @DisplayName("Verify nDCG@K computation against ideal ranking")
    void testNdcgAtK() {
        UUID rel1 = UUID.randomUUID();
        UUID rel2 = UUID.randomUUID();
        UUID nonRel = UUID.randomUUID();

        // Perfect ranking [rel1, rel2] -> nDCG = 1.0
        double perfect = RankingMetricsCalculator.computeNdcgAtK(List.of(rel1, rel2), Set.of(rel1, rel2), 2);
        assertThat(perfect).isEqualTo(1.0);

        // Imperfect ranking [nonRel, rel1] -> DCG = 1/log2(3) = 0.6309, IDCG = 1/log2(2) = 1.0 -> nDCG = ~0.6309
        double imperfect = RankingMetricsCalculator.computeNdcgAtK(List.of(nonRel, rel1), Set.of(rel1), 2);
        assertThat(imperfect).isLessThan(1.0).isGreaterThan(0.5);
    }

    @Test
    @DisplayName("Verify Latency Percentiles (P50, P95, P99)")
    void testLatencyPercentiles() {
        List<Long> latencies = List.of(10L, 20L, 30L, 40L, 50L, 60L, 70L, 80L, 90L, 100L);
        RankingMetricsCalculator.LatencyPercentiles percentiles = RankingMetricsCalculator.computeLatencyPercentiles(latencies);

        assertThat(percentiles.p50Ms()).isEqualTo(60.0);
        assertThat(percentiles.p95Ms()).isEqualTo(100.0);
        assertThat(percentiles.p99Ms()).isEqualTo(100.0);
    }

    @Test
    @DisplayName("Verify edge cases: Empty lists, zero K, disjoint targets")
    void testEdgeCases() {
        UUID doc1 = UUID.randomUUID();
        UUID doc2 = UUID.randomUUID();

        // Empty retrieved or empty targets
        assertThat(RankingMetricsCalculator.computePrecisionAtK(List.of(), Set.of(doc1), 5)).isEqualTo(0.0);
        assertThat(RankingMetricsCalculator.computeRecallAtK(List.of(), Set.of(doc1), 5)).isEqualTo(0.0);
        assertThat(RankingMetricsCalculator.computePrecisionAtK(List.of(doc1), Set.of(), 5)).isEqualTo(0.0);
        assertThat(RankingMetricsCalculator.computeRecallAtK(List.of(doc1), Set.of(), 5)).isEqualTo(0.0);
        assertThat(RankingMetricsCalculator.computeReciprocalRank(List.of(), Set.of(doc1))).isEqualTo(0.0);
        assertThat(RankingMetricsCalculator.computeNdcgAtK(List.of(), Set.of(doc1), 5)).isEqualTo(0.0);

        // K <= 0
        assertThat(RankingMetricsCalculator.computePrecisionAtK(List.of(doc1), Set.of(doc1), 0)).isEqualTo(0.0);
        assertThat(RankingMetricsCalculator.computeRecallAtK(List.of(doc1), Set.of(doc1), 0)).isEqualTo(0.0);
        assertThat(RankingMetricsCalculator.computeNdcgAtK(List.of(doc1), Set.of(doc1), 0)).isEqualTo(0.0);

        // Null checks
        assertThat(RankingMetricsCalculator.computePrecisionAtK(null, Set.of(doc1), 5)).isEqualTo(0.0);
        assertThat(RankingMetricsCalculator.computeRecallAtK(null, Set.of(doc1), 5)).isEqualTo(0.0);
        assertThat(RankingMetricsCalculator.computeReciprocalRank(null, Set.of(doc1))).isEqualTo(0.0);
        assertThat(RankingMetricsCalculator.computeNdcgAtK(null, Set.of(doc1), 5)).isEqualTo(0.0);
        assertThat(RankingMetricsCalculator.computeLatencyPercentiles(null).p50Ms()).isEqualTo(0.0);
    }

    @Test
    @DisplayName("Hand-verified multi-target nDCG@K comparison")
    void testHandVerifiedNdcg() {
        // Targets: [docA, docB, docC]
        // Case 1: Retrieved [nonRel, docA, nonRel, docB, docC]
        // Rank positions (1-based):
        // docA at 2 -> gain 1/log2(3) = 1/1.58496 = 0.63093
        // docB at 4 -> gain 1/log2(5) = 1/2.32193 = 0.43068
        // docC at 5 -> gain 1/log2(6) = 1/2.58496 = 0.38685
        // Total DCG@5 = 0.63093 + 0.43068 + 0.38685 = 1.44846
        //
        // Ideal ranking positions: 1, 2, 3
        // IDCG@5 = 1/log2(2) + 1/log2(3) + 1/log2(4) = 1.0 + 0.63093 + 0.50000 = 2.13093
        // nDCG@5 = 1.44846 / 2.13093 = 0.67973
        UUID docA = UUID.randomUUID();
        UUID docB = UUID.randomUUID();
        UUID docC = UUID.randomUUID();
        UUID nr1 = UUID.randomUUID();
        UUID nr2 = UUID.randomUUID();

        List<UUID> retrieved = List.of(nr1, docA, nr2, docB, docC);
        Set<UUID> targets = Set.of(docA, docB, docC);

        double ndcg = RankingMetricsCalculator.computeNdcgAtK(retrieved, targets, 5);
        assertThat(ndcg).isCloseTo(0.6797, within(0.005));

        // Recall@5 must be 3/3 = 1.0
        double recall = RankingMetricsCalculator.computeRecallAtK(retrieved, targets, 5);
        assertThat(recall).isEqualTo(1.0);

        // MRR must be 1/2 = 0.5
        double mrr = RankingMetricsCalculator.computeReciprocalRank(retrieved, targets);
        assertThat(mrr).isEqualTo(0.5);
    }
}
