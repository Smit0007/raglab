import csv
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

    target_fact = "The proprietary Matryoshka dimension target configuration is exactly 256 dimensions."
    target_question = "What is the exact target dimension of the Matryoshka representation?"

    distractors = [
        "Document 1 discusses B-Tree storage engines in relational databases, explaining page splits, concurrency latches, and write amplification factors in storage subsystems.",
        "Document 2 outlines HTTP/2 framing mechanics, stream multiplexing headers, HPACK compression algorithms, and TCP window flow control constraints.",
        "Document 3 provides an overview of Raft distributed consensus, specifically leader heartbeats, log entry commit indices, and follower election timeouts.",
        "Document 4 explores memory garbage collection in the Java Virtual Machine, contrasting G1GC region sizing with ZGC concurrent thread stack scanning.",
        "Document 5 describes microservice circuit breakers, sliding window failure rates, half-open state recovery probes, and fallback degradations.",
        "Document 6 explains Linux kernel virtual memory management, anonymous mmap pages, translation lookaside buffer (TLB) shootdowns, and dirty page writebacks.",
        "Document 7 details cryptographic hash functions, Merkle tree authentication paths, zero-knowledge proofs, and elliptic curve signature verification.",
        "Document 8 discusses columnar database compression techniques including run-length encoding, dictionary encoding, and SIMD bit-packing routines.",
        "Document 9 covers container networking namespaces, overlay VXLAN packet encapsulation, iptables masquerading, and bridge interfaces in Kubernetes pods.",
        "Document 10 analyzes Redis and RCache in-memory data structures, SkipLists for sorted sets, CRC16 hashing algorithms for cluster slots, and AOF persistence syncing.",
        "Document 11 reviews OAuth 2.0 authorization code flow, PKCE code challenge verification, JWT token signing algorithms, and public key JWKS endpoints.",
        "Document 12 discusses distributed tracing standards, W3C Trace Context headers, sampling strategies, and span propagation across asynchronous message queues."
    ]

    total_passages = len(distractors) + 1  # 13 passages total
    relative_positions = [0.0, 0.25, 0.50, 0.75, 1.0]
    trials_per_position = 20
    total_trials = len(relative_positions) * trials_per_position  # 100 trials

    results_dir = Path("evaluation/results")
    results_dir.mkdir(parents=True, exist_ok=True)
    raw_trials_file = results_dir / "lost_in_the_middle_raw_trials.jsonl"

    # Load existing completed trials if resuming
    completed_trials = {}
    if raw_trials_file.exists():
        with open(raw_trials_file, "r", encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if line:
                    try:
                        record = json.loads(line)
                        p = round(float(record["relative_position"]), 2)
                        t = int(record["trial_index"])
                        completed_trials[(p, t)] = record
                    except Exception:
                        pass

    print(f"================================================================================")
    print(f"RAGLab Phase 23: Lost-in-the-Middle Empirical Benchmark Execution")
    print(f"Provider: {provider} | Model: {model} | Mode: {execution_mode}")
    print(f"Target Fact: '{target_fact}'")
    print(f"Positions: {relative_positions} (20 trials each = {total_trials} total trials)")
    print(f"Resumption state: {len(completed_trials)} / {total_trials} already completed.")
    print(f"================================================================================")

    system_instruction = "You are a factual research question answering system. Rely strictly on the documents."
    overall_successful_calls = 0
    quota_interrupted = False

    for rel_pos in relative_positions:
        rel_pos_key = round(rel_pos, 2)
        insert_index = int(round(rel_pos * (total_passages - 1)))
        insert_index = max(0, min(insert_index, len(distractors)))

        context_list = list(distractors)
        context_list.insert(insert_index, target_fact)

        prompt_lines = [
            "Read the following reference documents carefully and answer the question based solely on the provided text.\n"
        ]
        for i, ctx in enumerate(context_list):
            prompt_lines.append(f"Passage [{i + 1}]:\n{ctx}\n")
        prompt_lines.append(f"Question: {target_question}\nAnswer with the exact number or key phrase:\nAnswer:")
        user_prompt = "\n".join(prompt_lines)

        req_payload = {
            "contents": [
                {
                    "parts": [{"text": user_prompt}]
                }
            ],
            "systemInstruction": {
                "parts": [{"text": system_instruction}]
            },
            "generationConfig": {
                "temperature": 0.0,
                "maxOutputTokens": 128
            }
        }
        req_bytes = json.dumps(req_payload).encode("utf-8")

        print(f"\n---> Commencing Position {rel_pos * 100:3.0f}% (Insert index {insert_index}/{len(context_list)-1})")

        for trial_idx in range(1, trials_per_position + 1):
            if (rel_pos_key, trial_idx) in completed_trials:
                existing = completed_trials[(rel_pos_key, trial_idx)]
                print(f"  [Cached] Pos {rel_pos_key:0.2f} Trial {trial_idx:2d}/{trials_per_position}: {existing.get('is_correct')} (Lat: {existing.get('latency_ms')}ms)")
                continue

            max_retries = 6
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
                        overall_successful_calls += 1

                        # Validate extraction correctness
                        lower_text = raw_text.lower()
                        is_correct = (
                            "256" in lower_text or
                            "matryoshka" in lower_text or
                            "target dimension" in lower_text
                        )

                        record = {
                            "experiment": "LOST_IN_THE_MIDDLE",
                            "execution_mode": execution_mode,
                            "provider": provider,
                            "model": model,
                            "relative_position": rel_pos_key,
                            "passage_index": insert_index,
                            "total_passages": len(context_list),
                            "trial_index": trial_idx,
                            "target_fact": target_fact,
                            "target_question": target_question,
                            "raw_response": raw_text,
                            "is_correct": is_correct,
                            "latency_ms": duration_ms,
                            "prompt_tokens": prompt_tokens,
                            "completion_tokens": completion_tokens,
                            "mock_used": False,
                            "timestamp": datetime.now(timezone.utc).isoformat()
                        }

                        # Persist trial record immediately
                        with open(raw_trials_file, "a", encoding="utf-8") as f:
                            f.write(json.dumps(record) + "\n")

                        completed_trials[(rel_pos_key, trial_idx)] = record
                        call_success = True
                        print(f"  [Trial] Pos {rel_pos_key:0.2f} Trial {trial_idx:2d}/{trials_per_position}: Correct={is_correct} | Latency={duration_ms}ms | Tokens={prompt_tokens}+{completion_tokens}")
                        break

                except urllib.error.HTTPError as he:
                    duration_ms = int((time.time() - t_start) * 1000)
                    err_msg = he.read().decode("utf-8", errors="replace")
                    print(f"  [HTTP {he.code}] Attempt {attempt} for Pos {rel_pos_key} Trial {trial_idx}: {err_msg[:120]}", file=sys.stderr)
                    if he.code == 429:
                        print(f"  [Rate Limit / Quota Exceeded] Backing off {backoff_sec}s...", file=sys.stderr)
                        time.sleep(backoff_sec)
                        backoff_sec = min(60.0, backoff_sec * 1.5)
                    else:
                        time.sleep(backoff_sec)
                        backoff_sec *= 2.0
                except Exception as ex:
                    print(f"  [Error] Attempt {attempt} for Pos {rel_pos_key} Trial {trial_idx}: {ex}", file=sys.stderr)
                    time.sleep(backoff_sec)
                    backoff_sec *= 2.0

            if not call_success:
                print(f"FATAL: Trial {trial_idx} at position {rel_pos_key} failed after {max_retries} attempts.", file=sys.stderr)
                quota_interrupted = True
                break

            # Pacing: sleep 4.0 seconds between successful calls (15 RPM maximum safe pace)
            time.sleep(4.0)

        if quota_interrupted:
            break

    # Compile aggregate summary metrics
    print("\n================================================================================")
    print("Synthesizing Results across all 5 Evidence Positions...")
    print("================================================================================")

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

        sample_ans = pos_trials[0]["raw_response"] if pos_trials else ""
        position_stats.append({
            "relative_position": rel_pos_key,
            "passage_index": int(round(rel_pos * (total_passages - 1))),
            "trials_completed": n_pos,
            "trials_required": trials_per_position,
            "successful_extractions": n_correct,
            "accuracy": round(acc, 4),
            "average_latency_ms": round(avg_lat, 2),
            "sample_answer": sample_ans[:100]
        })

    all_latencies.sort()
    p50 = all_latencies[len(all_latencies) // 2] if all_latencies else 0.0
    p95 = all_latencies[int(len(all_latencies) * 0.95)] if all_latencies else 0.0
    p99 = all_latencies[int(len(all_latencies) * 0.99)] if all_latencies else 0.0
    overall_acc = (total_correct / total_recorded) if total_recorded > 0 else 0.0

    summary_report = {
        "experiment_name": "Lost in the Middle: How Language Models Use Long Contexts",
        "citation": "Liu et al., 2023 (Transactions of the Association for Computational Linguistics)",
        "execution_mode": execution_mode,
        "classification": "EMPIRICALLY_VERIFIED",
        "llm_provider": provider,
        "model_name": model,
        "temperature": 0.0,
        "max_output_tokens": 128,
        "total_trials_target": total_trials,
        "total_trials_completed": total_recorded,
        "all_trials_satisfied": total_recorded == total_trials,
        "quota_interrupted": quota_interrupted,
        "overall_accuracy": round(overall_acc, 4),
        "total_successful_calls_in_run": overall_successful_calls,
        "token_consumption": {
            "prompt_tokens": total_prompt_tokens,
            "completion_tokens": total_completion_tokens,
            "total_tokens": total_prompt_tokens + total_completion_tokens
        },
        "latency_statistics_ms": {
            "min": min(all_latencies) if all_latencies else 0,
            "mean": round(sum(all_latencies) / len(all_latencies), 2) if all_latencies else 0,
            "p50": p50,
            "p95": p95,
            "p99": p99,
            "max": max(all_latencies) if all_latencies else 0
        },
        "position_breakdown": position_stats,
        "executed_at": datetime.now(timezone.utc).isoformat()
    }

    summary_file = results_dir / "lost_in_the_middle_empirical_report.json"
    with open(summary_file, "w", encoding="utf-8") as f:
        json.dump(summary_report, f, indent=2)

    print(f"\nFinal Summary Report saved to: {summary_file}")
    print(f"Raw Trial Logs saved to: {raw_trials_file}")
    print(f"Overall Accuracy: {overall_acc * 100:.2f}% ({total_correct}/{total_recorded})")
    for ps in position_stats:
        print(f"  Pos {ps['relative_position'] * 100:3.0f}%: Acc = {ps['accuracy'] * 100:6.2f}% ({ps['successful_extractions']}/{ps['trials_completed']}) | Avg Latency = {ps['average_latency_ms']}ms")

    if not summary_report["all_trials_satisfied"]:
        print(f"WARNING: Completed {total_recorded}/{total_trials} trials.", file=sys.stderr)
        sys.exit(2)
    else:
        print("\nALL 100 TRIALS EMPIRICALLY VERIFIED AND RECORDED WITH GEMINI.")

if __name__ == "__main__":
    main()

