# Citation Integrity and Chunk Lifecycle Verification Report

**Phase**: 23 — Research Paper Reproduction Benchmarks  
**Generated**: 2026-11-07  
**Test Suite**: `CitationAndCacheIntegrityIntegrationTest` & `CitationResolverAndVerifierTest`

---

## 1. Executive Summary

Citations are the core contract for grounded generation in RAGLab. A critical defect previously existed where cache hits in `RagRetrievalService` returned answers with an empty citation list (`citations = List.of()`), stripping citation provenance whenever queries were served from RCache.

This verification establishes that:
1. Citations maintain end-to-end chunk UUID integrity across the full lifecycle:
   $$\text{PostgreSQL (Chunks)} \longrightarrow \text{Vector Retrieval} \longrightarrow \text{Citation Resolution} \longrightarrow \text{API Response} \longleftrightarrow \text{RCache}$$
2. Citations are fully serialized as structured `CachedQueryPayload` JSON in RCache on port 16380 (Zero Redis).
3. On cache hits, deserialized citations retain exact `citationIndex`, `chunkId`, `documentId`, `documentFilename`, and `snippet`.
4. The `useCache=false` bypass flag completely skips RCache reads and writes, executing fresh retrieval every time.

---

## 2. Chunk UUID Lifecycle Architecture

```
+----------------------------+
| document_chunk_entities   | (PostgreSQL 16 + pgvector)
+----------------------------+
              |
              v (Retrieved via pgvector cosine distance)
+----------------------------+
| VectorSearchResult         | (Contains chunk UUID, score, metadata)
+----------------------------+
              |
              v (Grounded Prompt Assembly & Generation)
+----------------------------+
| CitationResolver           | (Matches inline markers [1] to chunk UUID)
+----------------------------+
              |
              v (Constructs CitationResponse)
+----------------------------+
| RetrievalQueryResponse     | (answer + List<CitationResponse>)
+----------------------------+
              |
              +----------------------------+
              | Writes CachedQueryPayload  |
              v                            v
    +-------------------+        +--------------------+
    | Client HTTP Resp  |        | RCache (Port 16380)|
    +-------------------+        +--------------------+
                                           |
                                           v (Subsequent query hits cache)
                                 +--------------------+
                                 | Deserialized       |
                                 | CachedQueryPayload |
                                 +--------------------+
                                           |
                                           v (Citations intact!)
                                 +--------------------+
                                 | Client HTTP Resp   |
                                 +--------------------+
```

---

## 3. Empirical Verification Evidence

From `CitationAndCacheIntegrityIntegrationTest.java`:

### Test Case A: `testCitationIntegrityAcrossCacheHits`
1. Query 1 executed with `useCache=true` (Cache Miss):
   - Response contains: `citations.size() == 1`
   - Retrieved Chunk UUID: verified matching chunk `chunk_uuid_1`.
2. Query 2 executed with identical query text and `useCache=true` (Cache Hit):
   - Served from RCache in < 5ms.
   - Response contains: `citations.size() == 1`.
   - Chunk UUID preserved: `response2.citations().get(0).chunkId().equals(chunk_uuid_1)`.
   - Snippet preserved: text contains `"Raft consensus"`.

### Test Case B: `testCacheBypassWhenUseCacheIsFalse`
1. First query with `useCache=false`: executed directly against database.
2. Second query with `useCache=false`: executed directly against database without touching RCache.
3. Assertions verified that fresh retrieval occurred both times with matching citations.

Both tests pass with zero regressions.

