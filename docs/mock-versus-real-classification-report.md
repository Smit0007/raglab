# Mock Versus Real Execution Classification Report

**Phase**: 23 — Research Paper Reproduction Benchmarks  
**Generated**: 2026-11-07  
**Auditor**: RAGLab Independent Validation Harness

---

## 1. Classification Hierarchy & Criteria

To maintain scientific integrity and prevent fabricated empirical claims, RAGLab enforces a strict 4-tier provenance taxonomy:

```
[Tier 1: EMPIRICALLY_VERIFIED]
   │  Must use live external cloud LLM (OpenAI, Anthropic, Gemini, DeepSeek)
   │  Verified API keys and authenticated responses.
   ▼
[Tier 2: PARTIALLY_EMPIRICAL_LOCAL_GATEWAY]
   │  Must use live local inference runtime (Ollama, vLLM) on host.
   │  Real neural model weights, local GPU/CPU compute.
   ▼
[Tier 3: MOCK_VALIDATION]
   │  Deterministic mock LLM client with rule-based phrase generation.
   │  Permitted only for software contract tests, regression, and CI.
   ▼
[Tier 4: BLOCKED]
      Requested REAL mode, but credentials, network, or engine are absent.
```

---

## 2. Classification Mapping by Experiment

| Experiment | Target Hypothesis | Execution Mode | Classification | Empirical Basis |
| :--- | :--- | :--- | :--- | :--- |
| **HyDE** (Gao et al., 2022) | Zero-shot hypothetical doc retrieval improves recall | `MOCK` | `MOCK_VALIDATION` | Pseudo-768 embeddings against live PostgreSQL vector store |
| **RRF** (Cormack et al., 2009) | Reciprocal Rank Fusion ($k=60$) balances rank signals | `MOCK` | `MOCK_VALIDATION` | Multi-query fusion evaluated against PostgreSQL pgvector |
| **Lost-in-the-Middle** (Liu et al., 2023) | U-shaped attention curve across 5 context positions | `MOCK` | `MOCK_VALIDATION` | 20 trials per position against deterministic regex extractor |
| **Strict Real Mode Test** | Fail-fast on absent LLM provider | `REAL` | `BLOCKED` | Correctly raised `LlmProviderUnavailableException` |

---

## 3. Provenance Envelope Schema

Every execution result emitted by `ResearchReproductionService` includes an immutable `ExperimentProvenance` payload:

```json
{
  "experimentId": "a52fc8f1-e0d9-4475-9d9f-fe9215d61aaa",
  "executionMode": "MOCK",
  "classification": "MOCK_VALIDATION",
  "provider": "OLLAMA",
  "model": "pseudo-768-dim",
  "temperature": 0.0,
  "gitCommit": "3a5d548fa52b2dab4fb33925497f3020dcd9c6d1",
  "datasetChecksumSha256": "3d11753a5d8085b4748c998956e98127d7ce4ad839a2516f6c1c807d718b0472",
  "executedAt": "2026-11-07T18:17:06.133581600Z"
}
```

This guarantees that no mock result can ever be misrepresented as genuine empirical proof in downstream benchmarks, dashboards, or academic audits.

