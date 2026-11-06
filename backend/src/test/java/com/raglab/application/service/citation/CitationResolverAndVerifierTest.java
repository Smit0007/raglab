package com.raglab.application.service.citation;

import com.raglab.application.dto.CitationResponse;
import com.raglab.application.dto.VectorSearchResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CitationResolverAndVerifierTest {

    private final CitationResolver resolver = new CitationResolver();
    private final CitationVerifier verifier = new CitationVerifier();

    private VectorSearchResult createChunk(UUID id, UUID docId, String content) {
        return new VectorSearchResult(
            id,
            docId,
            UUID.randomUUID(),
            0,
            content,
            content.split("\\s+").length,
            Map.of("page", 1),
            0.95
        );
    }

    @Test
    @DisplayName("CitationResolver: Maps inline citations [1], [2] to corresponding chunk metadata")
    void testResolveValidCitations() {
        UUID docId1 = UUID.randomUUID();
        UUID docId2 = UUID.randomUUID();
        UUID chunk1 = UUID.randomUUID();
        UUID chunk2 = UUID.randomUUID();

        List<VectorSearchResult> chunks = List.of(
            createChunk(chunk1, docId1, "Raft is designed to be easily understandable."),
            createChunk(chunk2, docId2, "Paxos provides state machine replication.")
        );

        Map<UUID, String> docNames = Map.of(
            docId1, "raft_spec.pdf",
            docId2, "paxos_simple.pdf"
        );

        String answer = "Raft is understandable [1], whereas Paxos provides replication [2].";

        CitationResolver.ResolutionResult result = resolver.resolve(answer, chunks, docNames);

        assertEquals(2, result.validCitations().size());
        assertTrue(result.outOfRangeIndices().isEmpty());

        CitationResponse c1 = result.validCitations().get(0);
        assertEquals(1, c1.citationIndex());
        assertEquals(chunk1, c1.chunkId());
        assertEquals(docId1, c1.documentId());
        assertEquals("raft_spec.pdf", c1.documentName());
        assertEquals(1, c1.pageNumber());

        CitationResponse c2 = result.validCitations().get(1);
        assertEquals(2, c2.citationIndex());
        assertEquals(chunk2, c2.chunkId());
        assertEquals(docId2, c2.documentName() != null ? c2.documentId() : null);
        assertEquals("paxos_simple.pdf", c2.documentName());
    }

    @Test
    @DisplayName("CitationResolver: Detects and isolates out-of-range citations (e.g., [99])")
    void testDetectOutOfRangeCitations() {
        UUID chunk1 = UUID.randomUUID();
        List<VectorSearchResult> chunks = List.of(
            createChunk(chunk1, UUID.randomUUID(), "Content for chunk 1")
        );

        String answer = "Valid fact [1]. Hallucinated source [99].";

        CitationResolver.ResolutionResult result = resolver.resolve(answer, chunks, Map.of());

        assertEquals(1, result.validCitations().size());
        assertEquals(1, result.validCitations().get(0).citationIndex());
        assertEquals(List.of(99), result.outOfRangeIndices());
    }

    @Test
    @DisplayName("CitationVerifier: Verifies grounded claims and flags unverified or out-of-range claims")
    void testVerifierGroundedness() {
        UUID chunk1 = UUID.randomUUID();
        List<VectorSearchResult> chunks = List.of(
            createChunk(chunk1, UUID.randomUUID(), "PostgreSQL pgvector provides approximate nearest neighbor indexing with HNSW.")
        );

        // Grounded claim
        String groundedAnswer = "pgvector provides nearest neighbor indexing with HNSW [1].";
        CitationResolver.ResolutionResult res1 = resolver.resolve(groundedAnswer, chunks, Map.of());
        CitationVerifier.VerificationReport rep1 = verifier.verify(groundedAnswer, chunks, res1);

        assertTrue(rep1.allClaimsGrounded());
        assertEquals(1, rep1.verifiedClaims());
        assertEquals(0, rep1.unverifiedClaims());

        // Ungrounded / fabricated claim with cited chunk 1
        String ungroundedAnswer = "Quantum computers run Shor's polynomial algorithm efficiently [1].";
        CitationResolver.ResolutionResult res2 = resolver.resolve(ungroundedAnswer, chunks, Map.of());
        CitationVerifier.VerificationReport rep2 = verifier.verify(ungroundedAnswer, chunks, res2);

        assertFalse(rep2.allClaimsGrounded());
        assertEquals(0, rep2.verifiedClaims());
        assertEquals(1, rep2.unverifiedClaims());
        assertEquals("UNVERIFIED", rep2.claims().get(0).status());

        // Out of range claim
        String outOfRangeAnswer = "Distributed consensus is achieved across quorum nodes [5].";
        CitationResolver.ResolutionResult res3 = resolver.resolve(outOfRangeAnswer, chunks, Map.of());
        CitationVerifier.VerificationReport rep3 = verifier.verify(outOfRangeAnswer, chunks, res3);

        assertFalse(rep3.allClaimsGrounded());
        assertEquals("OUT_OF_RANGE", rep3.claims().get(0).status());
    }
}

