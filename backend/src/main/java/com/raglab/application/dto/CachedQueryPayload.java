package com.raglab.application.dto;

import java.util.List;
import java.util.Map;

/**
 * Encapsulates the cached RAG query result payload stored in RCache.
 * Preserves complete citation metadata and execution metrics across cache hits.
 */
public record CachedQueryPayload(
    String answer,
    List<CitationResponse> citations,
    Map<String, Object> executionMetrics
) {
    public CachedQueryPayload {
        if (citations == null) citations = List.of();
        if (executionMetrics == null) executionMetrics = Map.of();
    }
}

