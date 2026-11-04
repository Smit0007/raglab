package com.raglab.application.service.retrieval;

import com.raglab.application.dto.VectorSearchRequest;
import com.raglab.application.dto.VectorSearchResult;
import com.raglab.application.service.VectorSearchService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class HybridRetrievalOrchestrator {

    private final VectorSearchService vectorSearchService;
    private final LexicalSearchService lexicalSearchService;
    private final ReciprocalRankFuser reciprocalRankFuser;

    public HybridRetrievalOrchestrator(
        VectorSearchService vectorSearchService,
        LexicalSearchService lexicalSearchService,
        ReciprocalRankFuser reciprocalRankFuser
    ) {
        this.vectorSearchService = vectorSearchService;
        this.lexicalSearchService = lexicalSearchService;
        this.reciprocalRankFuser = reciprocalRankFuser;
    }

    public List<VectorSearchResult> retrieveDense(
        UUID tenantId,
        float[] queryVector,
        int topK,
        double minScore,
        List<UUID> documentIds
    ) {
        VectorSearchRequest searchRequest = new VectorSearchRequest(
            tenantId,
            queryVector,
            topK,
            minScore,
            documentIds
        );
        return vectorSearchService.search(searchRequest);
    }

    public List<VectorSearchResult> retrieveLexical(
        UUID tenantId,
        String query,
        int topK,
        List<UUID> documentIds
    ) {
        return lexicalSearchService.search(tenantId, query, topK, documentIds);
    }

    public List<VectorSearchResult> retrieveHybrid(
        UUID tenantId,
        String query,
        float[] queryVector,
        int topK,
        double minScore,
        List<UUID> documentIds
    ) {
        // Retrieve top candidates from both branches
        // Fetch up to 2x topK (minimum 20) per branch to allow robust reciprocal rank fusion
        int candidatePoolSize = Math.max(topK * 2, 20);

        List<VectorSearchResult> denseCandidates = retrieveDense(
            tenantId,
            queryVector,
            candidatePoolSize,
            minScore,
            documentIds
        );

        List<VectorSearchResult> lexicalCandidates = retrieveLexical(
            tenantId,
            query,
            candidatePoolSize,
            documentIds
        );

        return reciprocalRankFuser.fuse(List.of(denseCandidates, lexicalCandidates), topK);
    }
}

