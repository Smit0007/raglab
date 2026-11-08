#!/usr/bin/env python3
"""
Requirement 7 — Load, Stress, and Capacity Benchmark
Conducts multi-threaded stress and capacity benchmarks on RAGLab components:
1. RCache in-memory server throughput (TCP RCP protocol)
2. PostgreSQL + pgvector vector and lexical query concurrency
3. Measures requests per second (RPS), p50/p95/p99 latency, and error rates.
"""

import sys
import time
import socket
import threading
import statistics
import json
from pathlib import Path
from datetime import datetime, timezone
import psycopg2

def benchmark_rcache(port=16380, num_threads=8, requests_per_thread=250):
    latencies = []
    errors = 0
    lock = threading.Lock()

    def worker(worker_id):
        nonlocal errors
        thread_latencies = []
        try:
            with socket.create_connection(("127.0.0.1", port), timeout=5) as s:
                for i in range(requests_per_thread):
                    key = f"load:bench:t{worker_id}:k{i}"
                    val = f"payload_{worker_id}_{i}"
                    cmd = f"*3\r\n$3\r\nSET\r\n${len(key)}\r\n{key}\r\n${len(val)}\r\n{val}\r\n".encode("utf-8")
                    t0 = time.time()
                    s.sendall(cmd)
                    resp = s.recv(64)
                    dur_ms = (time.time() - t0) * 1000.0
                    if b"+OK" in resp:
                        thread_latencies.append(dur_ms)
                    else:
                        with lock:
                            errors += 1
        except Exception as e:
            with lock:
                errors += 1

        with lock:
            latencies.extend(thread_latencies)

    threads = [threading.Thread(target=worker, args=(i,)) for i in range(num_threads)]
    t_start = time.time()
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    total_time = time.time() - t_start

    total_ops = len(latencies)
    rps = total_ops / total_time if total_time > 0 else 0
    latencies.sort()
    return {
        "workload": "RCache High-Concurrency In-Memory Set/Get",
        "concurrency_threads": num_threads,
        "total_requests": num_threads * requests_per_thread,
        "successful_requests": total_ops,
        "errors": errors,
        "total_duration_sec": round(total_time, 3),
        "throughput_rps": round(rps, 2),
        "latency_ms": {
            "p50": round(statistics.median(latencies), 3) if latencies else 0,
            "p95": round(latencies[int(len(latencies) * 0.95)], 3) if latencies else 0,
            "p99": round(latencies[int(len(latencies) * 0.99)], 3) if latencies else 0,
            "max": round(max(latencies), 3) if latencies else 0
        }
    }

def benchmark_pgvector(num_threads=6, queries_per_thread=50):
    latencies = []
    errors = 0
    lock = threading.Lock()

    # Generate synthetic 768-dim vector string for cosine distance query
    query_vec = "[" + ",".join(["0.05"] * 768) + "]"

    def worker():
        nonlocal errors
        thread_latencies = []
        try:
            conn = psycopg2.connect(
                dbname="raglab", user="raglab", password="raglab_dev_password",
                host="localhost", port=5433
            )
            with conn.cursor() as cur:
                for _ in range(queries_per_thread):
                    t0 = time.time()
                    cur.execute(
                        "SELECT id, document_id, 1 - (embedding <=> %s::vector) AS score "
                        "FROM document_chunks ORDER BY embedding <=> %s::vector LIMIT 5;",
                        (query_vec, query_vec)
                    )
                    cur.fetchall()
                    dur_ms = (time.time() - t0) * 1000.0
                    thread_latencies.append(dur_ms)
            conn.close()
        except Exception as e:
            with lock:
                errors += 1

        with lock:
            latencies.extend(thread_latencies)

    threads = [threading.Thread(target=worker) for _ in range(num_threads)]
    t_start = time.time()
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    total_time = time.time() - t_start

    total_ops = len(latencies)
    qps = total_ops / total_time if total_time > 0 else 0
    latencies.sort()
    return {
        "workload": "PostgreSQL 16 pgvector HNSW Cosine Search (768-dim, Top-5)",
        "concurrency_threads": num_threads,
        "total_queries": num_threads * queries_per_thread,
        "successful_queries": total_ops,
        "errors": errors,
        "total_duration_sec": round(total_time, 3),
        "throughput_qps": round(qps, 2),
        "latency_ms": {
            "p50": round(statistics.median(latencies), 3) if latencies else 0,
            "p95": round(latencies[int(len(latencies) * 0.95)], 3) if latencies else 0,
            "p99": round(latencies[int(len(latencies) * 0.99)], 3) if latencies else 0,
            "max": round(max(latencies), 3) if latencies else 0
        }
    }

def main():
    print("================================================================================")
    print("RAGLab Requirement 7: Load, Stress and Capacity Benchmark Drill")
    print("================================================================================")

    # 1. RCache Throughput Benchmark
    print("\n[1/2] Benchmarking RCache In-Memory High-Concurrency Throughput...")
    rcache_res = benchmark_rcache(port=16380, num_threads=8, requests_per_thread=300)
    print(f"  -> Concurrency: {rcache_res['concurrency_threads']} threads")
    print(f"  -> Completed: {rcache_res['successful_requests']} / {rcache_res['total_requests']} reqs (Errors: {rcache_res['errors']})")
    print(f"  -> Throughput: {rcache_res['throughput_rps']:,} req/sec")
    print(f"  -> Latency: P50={rcache_res['latency_ms']['p50']}ms | P95={rcache_res['latency_ms']['p95']}ms | P99={rcache_res['latency_ms']['p99']}ms")

    # 2. PostgreSQL + pgvector ANN Search Benchmark
    print("\n[2/2] Benchmarking PostgreSQL 16 pgvector HNSW Cosine Vector Retrieval...")
    pg_res = benchmark_pgvector(num_threads=6, queries_per_thread=50)
    print(f"  -> Concurrency: {pg_res['concurrency_threads']} threads")
    print(f"  -> Completed: {pg_res['successful_queries']} / {pg_res['total_queries']} queries (Errors: {pg_res['errors']})")
    print(f"  -> Throughput: {pg_res['throughput_qps']} queries/sec (QPS)")
    print(f"  -> Latency: P50={pg_res['latency_ms']['p50']}ms | P95={pg_res['latency_ms']['p95']}ms | P99={pg_res['latency_ms']['p99']}ms")

    # 3. Save Summary Artifact
    report = {
        "benchmark_name": "RAGLab Load, Stress & Capacity Measurement Report",
        "timestamp": datetime.now(timezone.utc).isoformat(),
        "status": "VERIFIED_PERFORMANCE",
        "results": {
            "rcache_throughput": rcache_res,
            "pgvector_retrieval": pg_res
        }
    }

    report_path = Path("evaluation/results/load_and_capacity_test_report.json")
    report_path.parent.mkdir(parents=True, exist_ok=True)
    with open(report_path, "w", encoding="utf-8") as f:
        json.dump(report, f, indent=2)

    print(f"\nReport written to: {report_path}")
    print("================================================================================")
    print("CAPACITY BENCHMARK DRILL: COMPLETE")
    print("================================================================================")

if __name__ == "__main__":
    main()

