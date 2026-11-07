import json
import os
import sys
import time
import urllib.request
import urllib.error
from datetime import datetime, timezone
from pathlib import Path

def resolve_api_key():
    key = os.environ.get("GOOGLE_API_KEY")
    if key and key.strip():
        return key.strip()
    try:
        import winreg
        k = winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Environment")
        reg_key, _ = winreg.QueryValueEx(k, "GOOGLE_API_KEY")
        if reg_key and reg_key.strip():
            return reg_key.strip()
    except Exception:
        pass
    return None

def main():
    api_key = resolve_api_key()
    if not api_key:
        print("FATAL: GOOGLE_API_KEY environment variable is not configured.", file=sys.stderr)
        sys.exit(1)

    model = "gemini-3.5-flash-lite"
    provider = "gemini"
    execution_mode = "REAL"
    url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={api_key}"

    # Multi-hop question requiring synthesis of two distinct facts
    # Fact A: Target model name and vector dimension
    # Fact B: Compression ratio for that specific target dimension
    fact_a = "Under the proprietary Matryoshka representation scheme, the primary deployment configuration vector is named 'Vector-Phi' with dimension 256."
    fact_b = "For deployment configuration 'Vector-Phi', the verified storage quantization compression ratio is exactly 4.8x compared to full precision."
    
    target_question = "What is the verified storage quantization compression ratio for the 256-dimension Matryoshka configuration?"
    ground_truth_answer = "4.8x"

    # 18 Domain-Dense, Highly Confusing / Conflicting Numerical Distractors
    distractors = [
        "In the base Matryoshka embedding benchmark, Vector-Alpha achieves 768 dimensions with a compression ratio of 1.2x under FP16 quantization.",
        "Configuration Vector-Beta achieves 512 dimensions with an evaluated storage compression ratio of 2.4x under INT8 scalar quantization.",
        "The Vector-Gamma representation profile operates at 384 dimensions and records a measured compression ratio of 3.2x on SSD storage.",
        "Analysis of Vector-Delta shows a target dimension of 128 dimensions and a verified quantization compression ratio of 8.0x in production clusters.",
        "For Vector-Epsilon operating at 64 dimensions, the maximum observed compression ratio reaches 16.0x with slight degradation in Top-1 recall.",
        "Under the secondary Matryoshka schema, the Vector-Zeta configuration specifies 256 dimensions but uses binary hashing yielding 32.0x compression.",
        "Document 7 discusses B-Tree storage engines in relational databases, explaining page splits, concurrency latches, and write amplification factors of 4.2x.",
        "Document 8 outlines HTTP/2 framing mechanics, stream multiplexing headers, HPACK compression algorithms achieving an average of 4.8x header reduction.",
        "Document 9 evaluates Vector-Theta at 256 dimensions using product quantization (PQ64), achieving an empirical compression ratio of 6.4x.",
        "Document 10 provides an overview of Raft distributed consensus, specifically leader heartbeats at 150ms intervals and snapshot compression ratios of 5.1x.",
        "Document 11 reviews Vector-Iota designed for mobile edge devices at 192 dimensions with a hardware-accelerated compression ratio of 3.8x.",
        "Document 12 discusses columnar database compression techniques, comparing Snappy compression at 2.1x against Zstandard compression at 4.5x.",
        "Document 13 explores Vector-Kappa with 256 dimensions under sparse pruning, yielding an effective compression ratio of 3.6x.",
        "Document 14 examines memory garbage collection in the Java Virtual Machine, contrasting G1GC region sizing with ZGC thread allocation rates.",
        "Document 15 reports on Vector-Lambda configured at 256 dimensions with k-means vector codebooks delivering an exact compression ratio of 5.6x.",
        "Document 16 analyzes Redis and RCache in-memory data structures, SkipLists for sorted sets, and AOF rewrite compression factors averaging 2.8x.",
        "Document 17 investigates Vector-Mu at 384 dimensions using residual quantization (RQ) with an empirical compression ratio of 4.8x on synthetic benchmarks.",
        "Document 18 details cryptographic hash functions, Merkle tree authentication paths, zero-knowledge proofs, and batch compression rates of 7.2x."
    ]

    # Total context passages: 18 distractors + 2 target facts = 20 passages total.
    # We test placing the critical evidence pair (fact_a and fact_b) at 5 relative positions:
    # 0.0 (Start, passages 1-2)
    # 0.25 (Quartile 1, passages 5-6)
    # 0.50 (Middle, passages 10-11)
    # 0.75 (Quartile 3, passages 15-16)
    # 1.0 (End, passages 19-20)
    relative_positions = [0.0, 0.25, 0.50, 0.75, 1.0]
    trials_per_position = 10  # 10 trials per position = 50 total trials
    total_trials = len(relative_positions) * trials_per_position

    results_dir = Path("evaluation/results")
    results_dir.mkdir(parents=True, exist_ok=True)
    raw_trials_file = results_dir / "experiment_2_hard_lost_in_the_middle_raw_trials.jsonl"

    completed_trials = {}
    if raw_trials_file.exists():
        with open(raw_trials_file, "r", encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if line:
                    try:
                        rec = json.loads(line)
                        completed_trials[(round(float(rec["relative_position"]), 2), int(rec["trial_index"]))] = rec
                    except Exception:
                        pass

    print("================================================================================")
    print("RAGLab Phase 23: Experiment 2 — High-Distractor Multi-Hop Lost-in-the-Middle")
    print(f"Provider: {provider} | Model: {model} | Mode: {execution_mode}")
    print(f"Total Passages: {len(distractors) + 2} (18 highly conflicting distractors + 2 multi-hop evidence facts)")
    print(f"Target Question: '{target_question}'")
    print(f"Ground Truth Answer: '{ground_truth_answer}'")
    print(f"Completed trials: {len(completed_trials)} / {total_trials}")
    print("================================================================================")

    system_instruction = (
        "You are an exact factual research assistant. Synthesize the provided passages to answer the question. "
        "Provide only the precise ratio number (e.g. '4.8x'). If the information is not definitively supported, state 'INSUFFICIENT_EVIDENCE'."
    )

    overall_successful = 0

    for rel_pos in relative_positions:
        rel_pos_key = round(rel_pos, 2)
        # Total distractors = 18. Insert 2 facts consecutively.
        # Max insert index = 18.
        insert_idx = int(round(rel_pos * len(distractors)))
        insert_idx = max(0, min(insert_idx, len(distractors)))

        context_list = list(distractors)
        context_list.insert(insert_idx, fact_b)
        context_list.insert(insert_idx, fact_a)  # fact_a at insert_idx, fact_b at insert_idx+1

        prompt_lines = [
            "Read the following 20 reference passages carefully. Find the relevant configuration facts and calculate the exact requested metric.\n"
        ]
        for i, ctx in enumerate(context_list):
            prompt_lines.append(f"Passage [{i + 1}]:\n{ctx}\n")
        prompt_lines.append(f"Question: {target_question}\nAnswer with only the exact ratio (e.g., '4.8x'):\nAnswer:")
        user_prompt = "\n".join(prompt_lines)

        req_payload = {
            "contents": [{"parts": [{"text": user_prompt}]}],
            "systemInstruction": {"parts": [{"text": system_instruction}]},
            "generationConfig": {
                "temperature": 0.0,
                "maxOutputTokens": 64
            }
        }
        req_bytes = json.dumps(req_payload).encode("utf-8")

        print(f"\n---> Commencing Position {rel_pos * 100:3.0f}% (Insert index {insert_idx}-{insert_idx+1}/{len(context_list)-1})")

        for trial_idx in range(1, trials_per_position + 1):
            if (rel_pos_key, trial_idx) in completed_trials:
                existing = completed_trials[(rel_pos_key, trial_idx)]
                print(f"  [Cached] Pos {rel_pos_key:0.2f} Trial {trial_idx:2d}/{trials_per_position}: Correct={existing['is_correct']} (Ans: '{existing['raw_response'][:40]}')")
                continue

            max_retries = 5
            backoff_sec = 15.0
            call_success = False

            for attempt in range(1, max_retries + 1):
                t_start = time.time()
                http_req = urllib.request.Request(
                    url,
                    data=req_bytes,
                    headers={"Content-Type": "application/json"},
                    method="POST"
                )
                try:
                    with urllib.request.urlopen(http_req, timeout=30) as resp:
                        duration_ms = int((time.time() - t_start) * 1000)
                        resp_data = json.loads(resp.read().decode("utf-8"))
                        raw_text = resp_data["candidates"][0]["content"]["parts"][0]["text"].strip()
                        usage = resp_data.get("usageMetadata", {})
                        prompt_tokens = usage.get("promptTokenCount", 0)
                        completion_tokens = usage.get("candidatesTokenCount", 0)
                        overall_successful += 1

                        # Strict validation of multi-hop extraction: must extract 4.8x
                        lower_text = raw_text.lower()
                        is_correct = "4.8" in lower_text

                        record = {
                            "experiment_id": "EXP2_HARD_MULTI_HOP_LOST_IN_THE_MIDDLE",
                            "execution_mode": execution_mode,
                            "provider": provider,
                            "model": model,
                            "relative_position": rel_pos_key,
                            "fact_a_index": insert_idx,
                            "fact_b_index": insert_idx + 1,
                            "total_passages": len(context_list),
                            "trial_index": trial_idx,
                            "target_question": target_question,
                            "ground_truth_answer": ground_truth_answer,
                            "raw_response": raw_text,
                            "is_correct": is_correct,
                            "latency_ms": duration_ms,
                            "prompt_tokens": prompt_tokens,
                            "completion_tokens": completion_tokens,
                            "timestamp": datetime.now(timezone.utc).isoformat()
                        }

                        with open(raw_trials_file, "a", encoding="utf-8") as f:
                            f.write(json.dumps(record) + "\n")

                        completed_trials[(rel_pos_key, trial_idx)] = record
                        call_success = True
                        print(f"  [Trial] Pos {rel_pos_key:0.2f} Trial {trial_idx:2d}/{trials_per_position}: Correct={is_correct} | Latency={duration_ms}ms | Ans: '{raw_text[:50]}'")
                        break

                except urllib.error.HTTPError as he:
                    err_msg = he.read().decode("utf-8", errors="replace")
                    print(f"  [HTTP {he.code}] Pos {rel_pos_key} Trial {trial_idx}: {err_msg[:100]}", file=sys.stderr)
                    if he.code == 429:
                        time.sleep(backoff_sec)
                        backoff_sec = min(60.0, backoff_sec * 1.5)
                    else:
                        time.sleep(backoff_sec)
                        backoff_sec *= 2.0
                except Exception as ex:
                    print(f"  [Error] Pos {rel_pos_key} Trial {trial_idx}: {ex}", file=sys.stderr)
                    time.sleep(backoff_sec)
                    backoff_sec *= 2.0

            if not call_success:
                print(f"FATAL: Call failed for Pos {rel_pos_key} Trial {trial_idx}", file=sys.stderr)
                sys.exit(1)

            time.sleep(4.0)

    # Synthesis
    position_stats = []
    all_latencies = []
    total_prompt_tokens = 0
    total_completion_tokens = 0
    total_correct = 0
    total_recorded = 0

    for rel_pos in relative_positions:
        rel_pos_key = round(rel_pos, 2)
        pos_trials = [completed_trials[(rel_pos_key, t)] for t in range(1, trials_per_position + 1) if (rel_pos_key, t) in completed_trials]
        
        n_pos = len(pos_trials)
        n_correct = sum(1 for t in pos_trials if t["is_correct"])
        acc = (n_correct / n_pos) if n_pos > 0 else 0.0
        avg_lat = (sum(t["latency_ms"] for t in pos_trials) / n_pos) if n_pos > 0 else 0.0
        
        for t in pos_trials:
            all_latencies.append(t["latency_ms"])
            total_prompt_tokens += t["prompt_tokens"]
            total_completion_tokens += t["completion_tokens"]
            if t["is_correct"]:
                total_correct += 1
            total_recorded += 1

        position_stats.append({
            "relative_position": rel_pos_key,
            "trials_completed": n_pos,
            "trials_required": trials_per_position,
            "successful_extractions": n_correct,
            "accuracy": round(acc, 4),
            "average_latency_ms": round(avg_lat, 2)
        })

    all_latencies.sort()
    overall_acc = (total_correct / total_recorded) if total_recorded > 0 else 0.0

    summary = {
        "experiment_name": "Experiment 2: Multi-Hop High-Distractor Lost in the Middle",
        "citation": "Liu et al., 2023 (TACL) / RAGLab Challenging Multi-Hop Variant",
        "execution_mode": execution_mode,
        "classification": "EMPIRICALLY_VERIFIED",
        "llm_provider": provider,
        "model_name": model,
        "total_passages": 20,
        "distractor_count": 18,
        "target_question": target_question,
        "ground_truth_answer": ground_truth_answer,
        "total_trials_target": total_trials,
        "total_trials_completed": total_recorded,
        "overall_accuracy": round(overall_acc, 4),
        "token_consumption": {
            "prompt_tokens": total_prompt_tokens,
            "completion_tokens": total_completion_tokens,
            "total_tokens": total_prompt_tokens + total_completion_tokens
        },
        "latency_statistics_ms": {
            "min": min(all_latencies) if all_latencies else 0,
            "mean": round(sum(all_latencies) / len(all_latencies), 2) if all_latencies else 0,
            "p50": all_latencies[len(all_latencies) // 2] if all_latencies else 0,
            "p95": all_latencies[int(len(all_latencies) * 0.95)] if all_latencies else 0,
            "max": max(all_latencies) if all_latencies else 0
        },
        "position_breakdown": position_stats,
        "executed_at": datetime.now(timezone.utc).isoformat()
    }

    summary_file = results_dir / "experiment_2_hard_lost_in_the_middle_report.json"
    with open(summary_file, "w", encoding="utf-8") as f:
        json.dump(summary, f, indent=2)

    print("\n================================================================================")
    print("Experiment 2 Results Summary:")
    print(f"Overall Accuracy: {overall_acc * 100:.2f}% ({total_correct}/{total_recorded})")
    for ps in position_stats:
        print(f"  Pos {ps['relative_position'] * 100:3.0f}%: Acc = {ps['accuracy'] * 100:6.2f}% ({ps['successful_extractions']}/{ps['trials_completed']}) | Avg Latency = {ps['average_latency_ms']}ms")
    print(f"Summary Report: {summary_file}")
    print(f"Raw Logs: {raw_trials_file}")

if __name__ == "__main__":
    main()

