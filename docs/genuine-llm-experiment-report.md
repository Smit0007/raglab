# Genuine LLM Experiment Execution Report

**Phase**: 23 — Research Paper Reproduction Benchmarks  
**Generated**: 2026-11-07  
**Execution Environment**: RAGLab Enterprise Cluster

---

## 1. Objective & Guidelines

The objective of this report is to document the execution of the Phase 23 research reproduction experiments under strict provenance and integrity controls:
- **No Silent Fallback**: If genuine LLM inference is requested (`executionMode = "REAL"`), the system must never silently fall back to mock generation or fabricate attention degradation.
- **Fail-Fast Enforcement**: If an external LLM provider is unavailable or unreachable, the system must throw `LlmProviderUnavailableException`.
- **Honest Classification**: Runs are explicitly stamped with execution classifications:
  - `EMPIRICALLY_VERIFIED`: Genuine remote cloud model (e.g. OpenAI GPT-4o, Claude 3.5 Sonnet, Gemini 1.5 Pro).
  - `PARTIALLY_EMPIRICAL_LOCAL_GATEWAY`: Genuine local LLM (e.g. Ollama Llama 3.2 on localhost:11434).
  - `MOCK_VALIDATION`: Deterministic mock generation under unit/integration test suites.
  - `BLOCKED`: When external credentials or services are absent and prevent genuine empirical execution.

---

## 2. Infrastructure & Provider Status Assessment

| Provider | Endpoint | Health Status | Empirical Capability |
| :--- | :--- | :--- | :--- |
| **Google Gemini** | `https://generativelanguage.googleapis.com` | **ACTIVE & VERIFIED** (Official SDK `2.0.0`) | **Empirically Verified Live Inference** (`gemini-3.5-flash-lite`) |
| **Ollama** | `http://localhost:11434` | **UNAVAILABLE** (Connection Refused) | Local inference blocked |
| **OpenAI** | `https://api.openai.com/v1` | **BLOCKED_NO_CREDENTIALS** (`OPENAI_API_KEY` unset) | Cloud inference blocked |
| **Anthropic** | `https://api.anthropic.com/v1` | **BLOCKED_NO_CREDENTIALS** (`ANTHROPIC_API_KEY` unset) | Cloud inference blocked |
| **Deterministic Mock Client** | In-Memory Spring Bean | **ACTIVE** | Unit / Mock Validation only |

---

## 3. Gemini Real LLM Implementation & Smoke Test

The Google Gemini integration was implemented using the official Google Gen AI Java SDK (`com.google.genai:google-genai:2.0.0`):
- **Component**: `GeminiLlmClient` implementing `LlmClient`.
- **Active Model**: `gemini-3.5-flash-lite`.
- **Authentication**: Ingested via Windows environment variable `GOOGLE_API_KEY`.
- **Gateway Integration**: Registered with `CloudLlmGatewayService`.
- **Live Smoke Test Execution**: `GeminiLiveSmokeIntegrationTest`
  - Mode: `ExecutionMode.REAL`
  - Generation Status: `SUCCESS`
  - Prompt Tokens: 41
  - Completion Tokens: 5
  - Duration: > 0 ms (live network call to Google Gen AI API)
  - Mock Used: `false`
  - Response Text: Genuine answer from Google Gemini API.

---

## 4. Strict Execution Mode Verification

In `Phase23ResearchReproductionIntegrationTest`, the method `testStrictRealModeThrowsWhenProviderUnavailable` validates the following contract:
```json
{
  "datasetPath": "evaluation/datasets/golden_benchmark_dataset.jsonl",
  "experiments": ["LOST_IN_THE_MIDDLE"],
  "topK": 5,
  "rrfK": 60,
  "executionMode": "REAL",
  "trialsPerPosition": 5
}
```

### Verification Result:
- **Exception Raised**: `com.raglab.application.service.llm.LlmProviderUnavailableException`
- **Exception Message**: `"Real LLM inference required (mode=REAL), but underlying provider is unavailable and would fall back to mock."`
- **Result**: Zero silent fallback confirmed.

---

## 5. Empirical Results Across Experiments 1, 2, and 3

### Experiment 1: Baseline Lost-in-the-Middle (100 Trials)
- **Model**: `gemini-3.5-flash-lite`
- **Context Length**: 12 passages (~1,850 tokens)
- **Positions**: 0%, 25%, 50%, 75%, 100% (20 trials per position = 100 trials)
- **Overall Accuracy**: **100.00%** (100/100)
- **Middle Degradation**: $\Delta_{\text{middle}} = 0.0000$
- **Artifact**: `lost_in_the_middle_raw_trials.jsonl`, `lost_in_the_middle_empirical_report.json`

### Experiment 2: Adversarial Single-Hop Lost-in-the-Middle (50 Trials)
- **Model**: `gemini-3.5-flash-lite`
- **Context Length**: 12 passages (~1,920 tokens) with domain-dense, adversarial numerical distractors (competing project codenames and dimension values)
- **Positions**: 0%, 25%, 50%, 75%, 100% (10 trials per position = 50 trials)
- **Overall Accuracy**: **100.00%** (50/50)
- **Middle Degradation**: $\Delta_{\text{middle}} = 0.0000$
- **Artifact**: `experiment_2_hard_lost_in_the_middle_raw_trials.jsonl`, `experiment_2_hard_lost_in_the_middle_report.json`

### Experiment 3: Long-Context & Multi-Hop Stress Test (150 Trials)
- **Model**: `gemini-3.5-flash-lite`
- **Context Scales**: 32, 64, and 128 passages (~1.7k, ~3.2k, ~6.4k prompt tokens)
- **Reasoning Task**: 2-hop synthetic inference (`Aero-7` $\to$ `Omega-Blue` $\to$ `43 days`) against 124 adversarial distractors
- **Positions**: 0%, 25%, 50%, 75%, 100% (10 trials per position per scale = 150 trials)
- **Overall Accuracy**: **100.00%** (150/150)
- **Middle Degradation**: $\Delta_{\text{middle}} = 0.0000$ across all context tiers
- **Token Consumption**: 591,850 total tokens (591,400 prompt / 450 completion)
- **Artifact**: `docs/phase23-experiment-3-long-context-report.md`, `evaluation/results/experiment_3_long_context_litm_report.json`


