"""
Phase 23: Research Paper Reproduction Benchmark Suite.
Empirically executes research reproduction against RAGLab backend evaluation API.
1. HyDE (Gao et al., 2022) - Evaluates dense baseline vs. hypothetical document embeddings.
2. Reciprocal Rank Fusion (Cormack et al., 2009) - Robust ranking fusion with k=60.
3. Lost in the Middle (Liu et al., 2023) - Evaluates attention and accuracy across 5 distinct context positions (0.0, 0.25, 0.5, 0.75, 1.0).

Outputs:
- JSON report: evaluation/results/research_benchmarks_report.json
- CSV report: evaluation/results/research_benchmarks_report.csv
"""

import csv
import json
import os
import sys
import urllib.request
import urllib.error
from pathlib import Path

BACKEND_URL = os.environ.get("RAGLAB_BACKEND_URL", "http://127.0.0.1:8080")
API_KEY = os.environ.get("RAGLAB_API_KEY", "default_dev_key_001")
TENANT_ID = os.environ.get("RAGLAB_TENANT_ID", "00000000-0000-0000-0000-000000000001")
DATASET_PATH = os.environ.get("RAGLAB_DATASET_PATH", "evaluation/datasets/golden_benchmark_dataset.jsonl")


def run_benchmarks():
    print(f"Connecting to live RAGLab Backend at {BACKEND_URL}...")
    url = f"{BACKEND_URL}/api/v1/evaluations/research/reproduce"
    
    payload = {
        "datasetPath": DATASET_PATH,
        "experiments": ["HYDE", "RRF", "LOST_IN_THE_MIDDLE"],
        "topK": 5,
        "rrfK": 60
    }
    data_bytes = json.dumps(payload).encode("utf-8")

    req = urllib.request.Request(
        url,
        data=data_bytes,
        headers={
            "Content-Type": "application/json",
            "X-API-Key": API_KEY,
            "X-Tenant-ID": TENANT_ID
        },
        method="POST"
    )

    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            if resp.status != 200:
                print(f"ERROR: Backend returned non-200 HTTP status: {resp.status}", file=sys.stderr)
                sys.exit(1)
            raw_body = resp.read().decode("utf-8")
            results = json.loads(raw_body)
    except urllib.error.URLError as e:
        print(f"FATAL: Failed to reach RAGLab backend at {url}: {e.reason}", file=sys.stderr)
        print("Note: In accordance with Phase 23 audit mandates, simulated or fixture-driven fallbacks are strictly prohibited.", file=sys.stderr)
        sys.exit(1)
    except Exception as ex:
        print(f"FATAL: Error executing research reproduction API: {ex}", file=sys.stderr)
        sys.exit(1)

    output_dir = Path(__file__).resolve().parent.parent / "results"
    output_dir.mkdir(parents=True, exist_ok=True)

    json_file = output_dir / "research_benchmarks_report.json"
    with open(json_file, "w", encoding="utf-8") as f:
        json.dump(results, f, indent=2)

    csv_file = output_dir / "research_benchmarks_report.csv"
    with open(csv_file, "w", newline="", encoding="utf-8") as f:
        writer = csv.writer(f)
        writer.writerow([
            "Experiment", "Classification", "Citation", "ExecutedAt",
            "Recall@5_Base", "Recall@5_Exp", "MRR_Base", "MRR_Exp", "nDCG@5_Base", "nDCG@5_Exp", "HypothesisMet"
        ])
        for r in results:
            exp_name = r.get("experimentName", "Unknown")
            classification = r.get("executionClassification", "N/A")
            citation = r.get("paperCitation", "N/A")
            executed_at = r.get("executedAt", "")

            base_metrics = r.get("aggregateBaselineMetrics", {})
            exp_metrics = r.get("aggregateExperimentalMetrics", {})

            writer.writerow([
                exp_name,
                classification,
                citation,
                executed_at,
                base_metrics.get("recall@5", "N/A"),
                exp_metrics.get("recall@5", "N/A"),
                base_metrics.get("mrr", "N/A"),
                exp_metrics.get("mrr", "N/A"),
                base_metrics.get("ndcg@5", "N/A"),
                exp_metrics.get("ndcg@5", "N/A"),
                r.get("empiricalHypothesisValidated", r.get("uCurveObserved", "N/A"))
            ])

    print(f"\n=================================================================")
    print(f"Phase 23 Research Paper Reproduction Completed Successfully")
    print(f"Empirical JSON Report: {json_file}")
    print(f"Empirical CSV Report:  {csv_file}")
    print(f"=================================================================")
    for item in results:
        print(f" - [{item.get('executionClassification', 'INFO')}] {item.get('experimentName')}")


if __name__ == "__main__":
    run_benchmarks()
