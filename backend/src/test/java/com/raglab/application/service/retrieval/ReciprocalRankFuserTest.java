package com.raglab.application.service.retrieval;

import com.raglab.application.dto.VectorSearchResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ReciprocalRankFuserTest {

    private final ReciprocalRankFuser fuser = new ReciprocalRankFuser();

    private VectorSearchResult createMockItem(UUID chunkId, String content) {
        return new VectorSearchResult(
            chunkId,
            UUID.randomUUID(),
            UUID.randomUUID(),
            0,
            content,
            10,
            Map.of(),
            null
        );
    }

    @Test
    @DisplayName("Should return empty list when given null or empty branches")
    void testEmptyBranches() {
        assertTrue(fuser.fuse(null, 5).isEmpty());
        assertTrue(fuser.fuse(List.of(), 5).isEmpty());
        assertTrue(fuser.fuse(List.of(List.of(), List.of()), 5).isEmpty());
    }

    @Test
    @DisplayName("Should correctly calculate RRF score with k=60 for items in single and multiple branches")
    void testRrfScoreCalculation() {
        UUID docA = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID docB = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID docC = UUID.fromString("00000000-0000-0000-0000-000000000003");

        // Dense branch: rank 1 = docA, rank 2 = docB
        List<VectorSearchResult> dense = List.of(
            createMockItem(docA, "Doc A"),
            createMockItem(docB, "Doc B")
        );

        // Lexical branch: rank 1 = docB, rank 2 = docC
        List<VectorSearchResult> lexical = List.of(
            createMockItem(docB, "Doc B"),
            createMockItem(docC, "Doc C")
        );

        List<VectorSearchResult> fused = fuser.fuse(List.of(dense, lexical), 3, 60);

        assertEquals(3, fused.size());

        // Expected RRF Scores (k = 60):
        // docB: 1/(60+2) + 1/(60+1) = 1/62 + 1/61 ≈ 0.016129 + 0.016393 = 0.032522
        // docA: 1/(60+1) = 1/61 ≈ 0.016393
        // docC: 1/(60+2) = 1/62 ≈ 0.016129
        assertEquals(docB, fused.get(0).chunkId(), "docB should be ranked first because it appears in both branches");
        assertEquals(docA, fused.get(1).chunkId(), "docA should be ranked second (rank 1 in dense)");
        assertEquals(docC, fused.get(2).chunkId(), "docC should be ranked third (rank 2 in lexical)");

        double expectedScoreB = (1.0 / 62.0) + (1.0 / 61.0);
        double expectedScoreA = 1.0 / 61.0;
        double expectedScoreC = 1.0 / 62.0;

        assertEquals(expectedScoreB, fused.get(0).score(), 1e-6);
        assertEquals(expectedScoreA, fused.get(1).score(), 1e-6);
        assertEquals(expectedScoreC, fused.get(2).score(), 1e-6);
    }

    @Test
    @DisplayName("Should deduplicate items within a branch preserving best rank")
    void testDeduplicationWithinBranch() {
        UUID docA = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID docB = UUID.fromString("00000000-0000-0000-0000-000000000002");

        // Branch with duplicate docA
        List<VectorSearchResult> branch = List.of(
            createMockItem(docA, "Doc A First"),
            createMockItem(docB, "Doc B"),
            createMockItem(docA, "Doc A Duplicate")
        );

        List<VectorSearchResult> fused = fuser.fuse(List.of(branch), 5, 60);

        assertEquals(2, fused.size());
        assertEquals(docA, fused.get(0).chunkId());
        assertEquals(1.0 / 61.0, fused.get(0).score(), 1e-6);
        assertEquals(docB, fused.get(1).chunkId());
        assertEquals(1.0 / 62.0, fused.get(1).score(), 1e-6);
    }

    @Test
    @DisplayName("Should deterministically break ties by chunkId ascending")
    void testDeterministicTieBreaking() {
        UUID id1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID id2 = UUID.fromString("00000000-0000-0000-0000-000000000002");

        // Branch 1 has id1 at rank 1
        List<VectorSearchResult> b1 = List.of(createMockItem(id1, "Item 1"));
        // Branch 2 has id2 at rank 1
        List<VectorSearchResult> b2 = List.of(createMockItem(id2, "Item 2"));

        // Both id1 and id2 have identical RRF score: 1/(60+1) = 1/61
        List<VectorSearchResult> fused = fuser.fuse(List.of(b1, b2), 2, 60);

        assertEquals(2, fused.size());
        assertEquals(id1, fused.get(0).chunkId(), "id1 should come first due to UUID ascending order tie-breaking");
        assertEquals(id2, fused.get(1).chunkId());
        assertEquals(fused.get(0).score(), fused.get(1).score());
    }

    @Test
    @DisplayName("Should respect topK constraint")
    void testTopKTruncation() {
        List<VectorSearchResult> branch = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            branch.add(createMockItem(UUID.randomUUID(), "Item " + i));
        }

        List<VectorSearchResult> fused = fuser.fuse(List.of(branch), 7);
        assertEquals(7, fused.size());
    }
}

