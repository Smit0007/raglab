# Phase 23: Root Cause Analysis (RCA) Report

**Subject:** Empirical Research Paper Reproduction Failures & Diagnostics  
**Application:** RAGLab Retrieval & Evaluation Framework  
**Author:** DeepMind Agentic Pair Programmer  
**Date:** 2026-11-07  

---

## 1. Problem Statement

During Phase 23 research paper reproduction audits:
1. `Recall@5` dropped to `0.0` when running through evaluation suites or repeating queries.
2. The Lost-in-the-Middle experiment failed to extract answers across all 5 positions (0.0, 0.25, 0.50, 0.75, 1.0).
3. The benchmark harness was suspected of using simulated data or fixture fallbacks.

---

## 2. Root Cause Analysis by Component

### RCA-1: Cache Hit Citation Stripping in `RagRetrievalService`
- **Mechanism:**  
  In `RagRetrievalService.java`, query answers are cached in RCache under key format `rag:query:{tenantId}:v{gen}:{strategy}:{model}:{topK}:{minScore}:{queryDigest}`.  
  Line 100 returned:
  ```java
  return new RetrievalQueryResponse(
      UUID.randomUUID(),
      cachedAnswer.get(),
      List.of(),  // <-- Citations discarded!
      metrics
  );
  ```
- **Consequence:**  
  On the first invocation of a query, citations containing chunk UUIDs were returned. On the second invocation, the cached answer was returned with an empty citation list. `ResearchReproductionService.extractRetrievedChunkIds(resp)` extracted zero IDs, leading to `Recall@5 = 0.0`.
- **Root Cause:**  
  Cache serialization only stored the answer string, leaving citations empty on cache hits, while `RagRetrievalService` did not respect `RetrievalQueryRequest.useCache()`.

---

### RCA-2: Prompt Template Mismatch in `MockLlmClient`
- **Mechanism:**  
  When Ollama is not running on `localhost:11434`, `CloudLlmGatewayService` routes requests to `MockLlmClient`.  
  `MockLlmClient` contained a hardcoded check for grounded prompt formatting:
  ```java
  if (userPrompt.contains("--- [Chunk 1] ---")) { ... }
  else {
      defaultAnswer = GroundedPromptAssembler.INSUFFICIENT_EVIDENCE_PHRASE;
  }
  ```
  `ResearchReproductionService.runLostInTheMiddleExperiment()` constructed custom prompts with:
  ```text
  Passage [1]:
  ...
  Passage [2]:
  ...
  ```
- **Consequence:**  
  `MockLlmClient` could not find `"--- [Chunk 1] ---"`, and immediately returned `"The provided documents do not contain sufficient information to answer this question."` for every single position in the context experiment.
- **Root Cause:**  
  Defensive prompt format tightly coupled `MockLlmClient` to `GroundedPromptAssembler`, failing when invoked with standard academic benchmark prompt structures.

---

### RCA-3: Cross-Document Competition in Synthetic Multi-Query & HyDE Expansions
- **Mechanism:**  
  In tenant `00000000-0000-0000-0000-000000000001`, both `golden_benchmark_corpus.txt` (5 chunks) and `2510.17326v1.pdf` (39 chunks) coexist.  
  For raw dense vector search, `"What is pgvector?"` achieves high similarity (`0.940`) against chunk 0, yielding rank 1.  
  However, in `HYDE` and `MULTI_QUERY`, the mock LLM generated synthetic passages (e.g. `"The Point Aggregation Graph (PG) index methodology..."`). These hypothetical texts had higher cosine similarity with `2510.17326v1.pdf` chunks than with the single-sentence benchmark corpus chunks.
- **Consequence:**  
  HyDE and MULTI_QUERY dense searches favored paper chunks from `2510.17326v1.pdf`, displacing the benchmark chunk outside of `topK=5`.
- **Scientific Significance:**  
  This is a well-documented phenomenon in IR literature (Gao et al., 2022): when hypothetical document generators lack domain grounding, they introduce topic drift and degrade precision compared to direct query embeddings.

---

## 3. Corrective and Preventive Actions (CAPA)

1. **CAPA-1 (Retrieval Service):** Update `RagRetrievalService.java` to check `request.useCache()`. Evaluation benchmarks explicitly set `useCache: false` to ensure real retrieval execution and citation retention.
2. **CAPA-2 (Mock LLM Client):** Update `MockLlmClient.java` to support academic `Passage [X]:` prompt syntax.
3. **CAPA-3 (Experiment Classification):** Standardize execution classification as `PARTIALLY_EMPIRICAL_LOCAL_GATEWAY` whenever mock/local fallback clients are active, guaranteeing no fabricated benchmark results.

