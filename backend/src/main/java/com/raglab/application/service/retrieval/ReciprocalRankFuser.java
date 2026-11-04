package com.raglab.application.service.retrieval;

import com.raglab.application.dto.VectorSearchResult;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Reciprocal Rank Fusion (RRF) implementation for fusing candidate lists from
 * multiple retrieval branches (e.g. dense vector and sparse lexical search).
 *
 * Formula:
 *   RRF_Score(d) = sum_{b in branches} 1.0 / (k + rank_b(d))
 *
 * where rank_b(d) is 1-based (rank 1 is best) and k defaults to 60.
 */
@Component
public class ReciprocalRankFuser {

    public static final int DEFAULT_K = 60;

    public List<VectorSearchResult> fuse(
        List<List<VectorSearchResult>> rankedBranches,
        int topK
    ) {
        return fuse(rankedBranches, topK, DEFAULT_K);
    }

    public List<VectorSearchResult> fuse(
        List<List<VectorSearchResult>> rankedBranches,
        int topK,
        int k
    ) {
        if (rankedBranches == null || rankedBranches.isEmpty()) {
            return List.of();
        }

        int targetLimit = topK > 0 ? topK : 5;
        Map<UUID, Double> scoreMap = new HashMap<>();
        Map<UUID, VectorSearchResult> itemMap = new HashMap<>();

        for (List<VectorSearchResult> branch : rankedBranches) {
            if (branch == null) {
                continue;
            }

            // Deduplicate items within the same branch preserving best rank
            Set<UUID> seenInBranch = new HashSet<>();
            int rank = 1;
            for (VectorSearchResult item : branch) {
                if (item == null || item.chunkId() == null) {
                    continue;
                }
                if (seenInBranch.add(item.chunkId())) {
                    double rrfContribution = 1.0 / (k + rank);
                    scoreMap.merge(item.chunkId(), rrfContribution, Double::sum);
                    itemMap.putIfAbsent(item.chunkId(), item);
                    rank++;
                }
            }
        }

        if (scoreMap.isEmpty()) {
            return List.of();
        }

        // Sort candidates primarily by RRF score descending,
        // with deterministic tie-breaking on chunkId UUID
        List<Map.Entry<UUID, Double>> sortedEntries = new ArrayList<>(scoreMap.entrySet());
        sortedEntries.sort((a, b) -> {
            int scoreComparison = Double.compare(b.getValue(), a.getValue());
            if (scoreComparison != 0) {
                return scoreComparison;
            }
            return a.getKey().compareTo(b.getKey());
        });

        List<VectorSearchResult> result = new ArrayList<>();
        int count = 0;
        for (Map.Entry<UUID, Double> entry : sortedEntries) {
            if (count >= targetLimit) {
                break;
            }
            VectorSearchResult rawItem = itemMap.get(entry.getKey());
            // Produce new VectorSearchResult with the fused RRF score
            result.add(new VectorSearchResult(
                rawItem.chunkId(),
                rawItem.documentId(),
                rawItem.tenantId(),
                rawItem.chunkIndex(),
                rawItem.content(),
                rawItem.tokenCount(),
                rawItem.metadata(),
                entry.getValue()
            ));
            count++;
        }

        return Collections.unmodifiableList(result);
    }
}

