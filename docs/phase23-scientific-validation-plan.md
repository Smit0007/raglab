# RAGLab Phase 23 — Final Scientific Validation & Acceptance Plan

## Objective
Establish complete, rigorous scientific validation for Phase 23 research paper reproduction, citation integrity across RCache, ground-truth validation, genuine LLM execution modes, experiment provenance, and full reproducibility.

---

## 1. Workstream 1: Ground-Truth Validation & Ranking Metrics
- **Objective:** Independently verified relevance judgments and mathematical calculation proofs.
- **Components:**
  - Create `com.raglab.application.service.evaluation.GroundTruthRelevanceService` to validate dataset document identity, tenant ownership, indexed chunks, and gold labels against PostgreSQL `golden_qa_cases` and `document_chunks`.
  - Extend `RankingMetricsCalculatorTest` with edge cases, multi-target documents, tie-breakers, and manually proven examples of Recall@K, MRR, Precision@K, and nDCG@K.
- **Acceptance:** Unit tests proving exact agreement with manual calculations without metric tampering.

---

## 2. Workstream 2: Citation Integrity & Cache Serialization Lifecycle
- **Objective:** Guarantee chunk UUID lifecycle: PostgreSQL -> Retrieval -> Citation Resolution -> API Response -> RCache -> Cache Hit.
- **Components:**
  - Implement `CachedQueryPayload(String answer, List<CitationResponse> citations, Map<String, Object> metrics)`.
  - Update `RagRetrievalService.java` to serialize and deserialize `CachedQueryPayload` via Jackson in RCache under tenant cache generation keys.
  - Implement cache-hit, cache-miss, cache-disabled, cache-invalidation, and tenant-isolation tests confirming 100% citation preservation upon cache hits.
- **Acceptance:** Repeated queries returning cache hits retain complete citation lists with valid chunk UUIDs.

---

## 3. Workstream 3: Genuine LLM Evaluation Modes & Lost-in-the-Middle
- **Objective:** Implement explicit `MOCK` and `REAL` execution modes without silent fallback.
- **Components:**
  - Enhance `CloudLlmGatewayService` and `EvaluatorLlmProvider` to support strict `ExecutionMode.REAL` and `ExecutionMode.MOCK`.
  - In `REAL` mode: require functioning configured provider (Ollama / Cloud); throw explicit `LlmProviderUnavailableException` if unavailable; never silently fall back to `MockLlmClient`; record provider, model, latency, and decoding parameters.
  - In `Lost-in-the-Middle`: support multi-trial execution (20 trials per position across 0.0, 0.25, 0.50, 0.75, 1.0) with configurable temperature, seed, and raw output preservation.
  - Classify tests honestly as `MOCK_VALIDATION` or `BLOCKED` if real LLM is unreachable.
- **Acceptance:** Real execution mode is strictly isolated from mock validation; failure to connect raises an explicit exception rather than masked success.

---

## 4. Workstream 4: Experiment Provenance & Scientific Classification
- **Objective:** Strict provenance tracking and separate categorization of mock vs. real experiments.
- **Components:**
  - Introduce `ExperimentProvenance(UUID experimentId, String executionMode, String classification, String gitCommit, String datasetChecksum, String provider, String model, Double temperature, Instant timestamp)`.
  - Ensure aggregate reporting never contaminates genuine model metrics with mock results.
- **Acceptance:** Every benchmark result includes full provenance metadata.

---

## 5. Workstream 5: Reproducibility Manifest & Full Verification
- **Objective:** Persist raw observations, reproducible manifests, and generate comprehensive reports.
- **Components:**
  - Generate:
    - `docs/ground-truth-validation-report.md`
    - `docs/citation-integrity-report.md`
    - `docs/genuine-llm-experiment-report.md`
    - `docs/mock-versus-real-classification-report.md`
    - `docs/reproducibility-manifest.json`
    - `docs/phase23-final-acceptance-report.md`
    - Update `docs/master-implementation-roadmap.md`
  - Re-run complete backend regression suite and Python benchmark harness.
- **Acceptance:** Full backend build exits 0; all deliverables produced and verified.

