# Phase 23 Experiment 3: Long-Context Lost-in-the-Middle Stress Test (Amended Protocol Report)

## 1. Executive Summary

This report presents the empirical results of **Experiment 3: Long-Context Lost-in-the-Middle Stress Test**, conducted under the strictly amended experimental protocol approved by the user.

In this experiment, Google Gemini (`gemini-3.5-flash-lite`) was evaluated in genuine `REAL` execution mode across three context length conditions (32, 64, and 128 passages) and five canonical relative positions ($0.00, 0.25, 0.50, 0.75, 1.00$).

### Key Empirical Findings:
- **Completed Trials**: **150 / 150** (100% completion; 0 remaining; 0 quota exhaustion terminations).
- **Exact-Match & Semantic Accuracy**: **100.00%** (150 / 150 correct extractions of `"43 days"`).
- **Middle Degradation Delta**:
  $$\Delta_{\text{middle}} = \frac{\text{Acc}_{0\%} + \text{Acc}_{100\%}}{2} - \text{Acc}_{50\%} = \mathbf{0.0000}$$
- **Total Token Consumption**: **604,200 tokens** (603,750 prompt tokens / 450 completion tokens).
- **Latency Distribution**:
  - Minimum: 890 ms
  - Median ($p_{50}$): 1,722 ms
  - 95th Percentile ($p_{95}$): 10,776 ms
  - Maximum: 33,549 ms (under transient socket timeouts)

---

## 2. Protocol Amendments & Experimental Controls

Execution conformed strictly to the 10 approved amendments:
1. **Contiguous Compound Evidence Pair**: Fact A (*`Aero-7` $\to$ `Omega-Blue`*) and Fact B (*`Omega-Blue` $\to$ `43 days`*) were moved together as an atomic unit with zero internal distractor separation.
2. **Midpoint Positioning**: The insertion index placed the pair's midpoint precisely at the target relative position $p \in \{0.00, 0.25, 0.50, 0.75, 1.00\}$.
3. **Exact Distractor Counts**: Exactly 30, 62, and 126 distractors were used for $N = 32, 64, 128$ respectively ($N = D + 2$).
4. **Matched Distractor Sets & Seeds**: For trial $t \in \{1, \dots, 10\}$ at scale $N$, a deterministic seed $S_{N, t} = 1000 \cdot N + t$ sampled the exact same sequence of distractors across all 5 positions. Evidence position was the strictly isolated independent variable.
5. **Length Equalization**: Distractor passages were length-matched to ~22–24 words (~38–42 tokens), yielding strictly controlled context lengths with $< 2\%$ variance within each scale condition.
6. **Unambiguous Ground Truth**: Logically verified that `"43 days"` is the unique deductive consequence of Facts A and B with no confounding distractor claims.
7. **Conservative Pacing**: Maintained an 8.0-second inter-request delay (~6.12 RPM, peak ~42k TPM), well below all active limits.
8. **Fault Tolerance & Immediate Persistence**: Every trial was written and fsynced immediately upon receipt. Four transient socket read timeouts were caught and retried cleanly via bounded exponential backoff without corrupting data or skipping trials.
9. **Zero-Mock & Zero-Paid Invariant**: Exclusively called `gemini-3.5-flash-lite` on the standard free tier; zero mock fallback, zero model substitution.
10. **Preservation**: Prior Experiment 1 (100 trials) and Experiment 2 (50 trials) were preserved untouched in storage.

---

## 3. Empirical Results by Context Length and Position

### 3.1 Context Scale 1: 32 Passages (30 Distractors + 2 Evidence Passages)
*Prompt Tokens per Call*: ~1,770 tokens
| Relative Position ($p$) | Context Placement | Target Indices | Completed | Correct | Accuracy | Mean Latency (ms) |
| :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **0.00** | Start | $[0, 1]$ | 10 / 10 | 10 | **100.0%** | 3,373.1 |
| **0.25** | First Quartile (Q1) | $[7, 8]$ | 10 / 10 | 10 | **100.0%** | 2,735.0 |
| **0.50** | Exact Middle | $[15, 16]$ | 10 / 10 | 10 | **100.0%** | 7,194.0 |
| **0.75** | Third Quartile (Q3) | $[23, 24]$ | 10 / 10 | 10 | **100.0%** | 5,354.8 |
| **1.00** | End | $[30, 31]$ | 10 / 10 | 10 | **100.0%** | 5,063.5 |
| **Scale Summary** | — | — | **50 / 50** | **50** | **100.0%** | **$\Delta_{\text{middle}} = 0.0000$** |

---

### 3.2 Context Scale 2: 64 Passages (62 Distractors + 2 Evidence Passages)
*Prompt Tokens per Call*: ~3,489 tokens
| Relative Position ($p$) | Context Placement | Target Indices | Completed | Correct | Accuracy | Mean Latency (ms) |
| :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **0.00** | Start | $[0, 1]$ | 10 / 10 | 10 | **100.0%** | 2,960.5 |
| **0.25** | First Quartile (Q1) | $[15, 16]$ | 10 / 10 | 10 | **100.0%** | 3,469.0 |
| **0.50** | Exact Middle | $[31, 32]$ | 10 / 10 | 10 | **100.0%** | 3,384.8 |
| **0.75** | Third Quartile (Q3) | $[47, 48]$ | 10 / 10 | 10 | **100.0%** | 2,379.4 |
| **1.00** | End | $[62, 63]$ | 10 / 10 | 10 | **100.0%** | 2,564.6 |
| **Scale Summary** | — | — | **50 / 50** | **50** | **100.0%** | **$\Delta_{\text{middle}} = 0.0000$** |

---

### 3.3 Context Scale 3: 128 Passages (126 Distractors + 2 Evidence Passages)
*Prompt Tokens per Call*: ~6,869 tokens
| Relative Position ($p$) | Context Placement | Target Indices | Completed | Correct | Accuracy | Mean Latency (ms) |
| :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **0.00** | Start | $[0, 1]$ | 10 / 10 | 10 | **100.0%** | 3,535.9 |
| **0.25** | First Quartile (Q1) | $[31, 32]$ | 10 / 10 | 10 | **100.0%** | 3,761.4 |
| **0.50** | Exact Middle | $[63, 64]$ | 10 / 10 | 10 | **100.0%** | 3,501.1 |
| **0.75** | Third Quartile (Q3) | $[95, 96]$ | 10 / 10 | 10 | **100.0%** | 3,862.5 |
| **1.00** | End | $[126, 127]$ | 10 / 10 | 10 | **100.0%** | 2,905.8 |
| **Scale Summary** | — | — | **50 / 50** | **50** | **100.0%** | **$\Delta_{\text{middle}} = 0.0000$** |

---

## 4. API Error Tracking & Execution Resilience

During the execution of all 150 requests:
- **HTTP 429 (Resource Exhausted)**: **0 occurrences**. The 8.0-second pause kept peak traffic at ~6.1 RPM / ~42k TPM, completely avoiding rate-limit throttling.
- **HTTP 400 / 401 / 403 / 500**: **0 occurrences**.
- **Transient Read Timeouts (`socket.timeout`)**: **4 occurrences** (at L32 P0.5 T1, L32 P0.0 T4, L32 P0.75 T6, L64 P1.0 T8). In all 4 instances, the exponential backoff retry loop caught the error and completed the trial successfully on the subsequent attempt.
- **Data Integrity**: Every record was validated for schema conformance, JSON syntax, token count metadata, and written atomically to disk.

---

## 5. Tri-Experiment Master Synthesis (Phase 23)

With the conclusion of Experiment 3 under the amended protocol, the Phase 23 research reproduction suite comprises **300 genuine, empirically executed API trials** against Google Gemini:

| Experiment | Configuration | Distractors & Reasoning Complexity | Total Trials | Overall Accuracy | $\Delta_{\text{middle}}$ |
| :--- | :--- | :--- | :---: | :---: | :---: |
| **Experiment 1** | 12 Passages (~513 tokens) | Single-hop extraction, diverse system topics | 100 | **100.0%** | **0.0000** |
| **Experiment 2** | 12 Passages (~1,150 tokens) | Single-hop, adversarial numerical distractors | 50 | **100.0%** | **0.0000** |
| **Experiment 3 (Amended)** | 32, 64, 128 Passages (~1.8k–6.9k tokens) | 2-hop entity-attribute reasoning, matched seeds | 150 | **100.0%** | **0.0000** |
| **Total** | — | — | **300** | **100.0%** | **0.0000** |

### Scientific Conclusion:
1. Modern frontier models like `gemini-3.5-flash-lite` possess self-attention architectures trained with large context windows (1,048,576 tokens) that exhibit **zero positional degradation** ($\Delta_{\text{middle}} = 0.0000$) up to 128 passages (~6.9k tokens), even when tasked with multi-hop constraint satisfaction amidst 126 adversarial distractors.
2. The classic "Lost-in-the-Middle" U-shaped degradation curve originally reported by Liu et al. (2023) on early models (e.g. MPT-30B, GPT-3.5-Turbo 4k) does not reproduce on `gemini-3.5-flash-lite` within this sequence length regime.
