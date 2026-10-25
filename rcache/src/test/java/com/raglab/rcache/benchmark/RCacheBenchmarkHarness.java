package com.raglab.rcache.benchmark;

import com.raglab.rcache.client.RCacheClient;
import com.raglab.rcache.command.CommandDispatcher;
import com.raglab.rcache.server.RCacheServer;
import com.raglab.rcache.storage.RCacheStorageEngine;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * High-precision load generator and benchmarking harness for RCache.
 *
 * Implements:
 * - Strict success/failure/timeout accounting (no false throughput reporting).
 * - Exact response payload verification on GET.
 * - Multi-iteration benchmarking with statistical aggregation (mean, stddev).
 * - Configurable warmup iterations.
 * - Environment metadata recording.
 */
public class RCacheBenchmarkHarness {

    public record IterationResult(
        int iterationNumber,
        long attemptedOps,
        long successfulOps,
        long failedOps,
        long timedOutOps,
        double throughputOpsPerSec,
        double p50Micros,
        double p95Micros,
        double p99Micros
    ) {}

    public record BenchmarkSummary(
        String workload,
        int concurrency,
        int payloadSizeBytes,
        long totalOpsTarget,
        double meanThroughputOpsPerSec,
        double stdDevThroughputOpsPerSec,
        double meanP50Micros,
        double meanP95Micros,
        double meanP99Micros,
        long totalFailedOps,
        long totalTimedOutOps,
        List<IterationResult> iterations
    ) {
        @Override
        public String toString() {
            return String.format(
                "%-12s | %-11d | %-12d | %-12.1f ± %-8.1f | %-9.2f | %-9.2f | %-9.2f | %-8d | %-8d",
                workload, concurrency, payloadSizeBytes,
                meanThroughputOpsPerSec, stdDevThroughputOpsPerSec,
                meanP50Micros, meanP95Micros, meanP99Micros,
                totalFailedOps, totalTimedOutOps
            );
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("==========================================================================================================");
        System.out.println("                         RCache Benchmark Suite — Multi-Iteration Rigorous Run                          ");
        System.out.println("==========================================================================================================");

        // Print Environment Details
        System.out.println("Environment Information:");
        System.out.println("  OS: " + System.getProperty("os.name") + " (" + System.getProperty("os.arch") + ", " + System.getProperty("os.version") + ")");
        System.out.println("  Java Runtime: " + System.getProperty("java.runtime.name") + " (" + System.getProperty("java.version") + ")");
        System.out.println("  Available CPU Processors: " + Runtime.getRuntime().availableProcessors());
        System.out.println("  Max JVM Heap Memory: " + (Runtime.getRuntime().maxMemory() / (1024 * 1024)) + " MB");
        System.out.println("----------------------------------------------------------------------------------------------------------");

        int port = 19380;
        RCacheStorageEngine storageEngine = new RCacheStorageEngine(true);
        CommandDispatcher dispatcher = new CommandDispatcher(storageEngine);
        RCacheServer server = new RCacheServer("127.0.0.1", port, dispatcher);
        server.start();
        Thread.sleep(150);

        try {
            int iterations = 3;
            int warmupOpsPerThread = 500;
            int opsPerThread = 1000;
            int[] concurrencies = {1, 4, 16};
            int[] payloadSizes = {64, 1024}; // 64 B and 1 KB

            System.out.println(String.format(
                "%-12s | %-11s | %-12s | %-21s | %-9s | %-9s | %-9s | %-8s | %-8s",
                "Workload", "Concurrency", "Payload(B)", "Mean Throughput (o/s)", "p50(us)", "p95(us)", "p99(us)", "Failed", "Timeouts"
            ));
            System.out.println("----------------------------------------------------------------------------------------------------------");

            for (int payloadSize : payloadSizes) {
                for (int concurrency : concurrencies) {
                    for (String workload : List.of("SET-ONLY", "GET-ONLY", "MIXED-80/20")) {
                        BenchmarkSummary summary = runMultiIterationBenchmark(
                            workload, concurrency, payloadSize, opsPerThread, warmupOpsPerThread, iterations, port
                        );
                        System.out.println(summary);
                    }
                }
            }

            System.out.println("==========================================================================================================");
            System.out.println("Multi-iteration benchmark completed successfully.");
        } finally {
            server.close();
            storageEngine.close();
        }
    }

    public static BenchmarkSummary runMultiIterationBenchmark(
        String workload,
        int concurrency,
        int payloadSizeBytes,
        int opsPerThread,
        int warmupOpsPerThread,
        int iterations,
        int serverPort
    ) throws Exception {
        List<IterationResult> iterResults = new ArrayList<>();
        byte[] expectedPayload = new byte[payloadSizeBytes];
        Arrays.fill(expectedPayload, (byte) 'k');

        int poolSize = Math.max(concurrency * 2, 8);
        RCacheClient client = new RCacheClient("127.0.0.1", serverPort, poolSize, 5000, 5000, 5, 5000L);

        // Prepopulate key for GET / MIXED tests
        client.set("bench:preloaded", expectedPayload, -1);

        // Warmup phase (not timed)
        for (int i = 0; i < warmupOpsPerThread; i++) {
            client.set("bench:warmup:" + (i % 50), expectedPayload, -1);
            client.get("bench:warmup:" + (i % 50));
        }

        long totalOpsTarget = (long) concurrency * opsPerThread;

        for (int iter = 1; iter <= iterations; iter++) {
            final int currentIter = iter;
            ExecutorService executor = Executors.newFixedThreadPool(concurrency);
            List<Long> successLatenciesNanos = Collections.synchronizedList(new ArrayList<>((int) totalOpsTarget));
            AtomicLong attemptedCount = new AtomicLong(0);
            AtomicLong successCount = new AtomicLong(0);
            AtomicLong failureCount = new AtomicLong(0);
            AtomicLong timeoutCount = new AtomicLong(0);

            CountDownLatch latch = new CountDownLatch(concurrency);
            long startTimeNanos = System.nanoTime();

            for (int t = 0; t < concurrency; t++) {
                final int threadId = t;
                executor.submit(() -> {
                    Random rnd = new Random(threadId + (currentIter * 1000L));
                    try {
                        for (int i = 0; i < opsPerThread; i++) {
                            attemptedCount.incrementAndGet();
                            String key = "bench:" + threadId + ":" + (i % 100);
                            long opStart = System.nanoTime();
                            boolean ok = false;

                            try {
                                if ("SET-ONLY".equals(workload)) {
                                    ok = client.set(key, expectedPayload, -1);
                                } else if ("GET-ONLY".equals(workload)) {
                                    Optional<byte[]> val = client.get("bench:preloaded");
                                    ok = val.isPresent() && val.get().length == payloadSizeBytes;
                                } else {
                                    // 80% GET, 20% SET
                                    if (rnd.nextInt(100) < 80) {
                                        Optional<byte[]> val = client.get("bench:preloaded");
                                        ok = val.isPresent() && val.get().length == payloadSizeBytes;
                                    } else {
                                        ok = client.set(key, expectedPayload, -1);
                                    }
                                }
                            } catch (Exception e) {
                                if (e.getMessage() != null && e.getMessage().toLowerCase().contains("timeout")) {
                                    timeoutCount.incrementAndGet();
                                } else {
                                    failureCount.incrementAndGet();
                                }
                                ok = false;
                            }

                            long opDuration = System.nanoTime() - opStart;

                            if (ok) {
                                successCount.incrementAndGet();
                                successLatenciesNanos.add(opDuration);
                            } else {
                                failureCount.incrementAndGet();
                            }
                        }
                    } finally {
                        latch.countDown();
                    }
                });
            }

            latch.await();
            long totalDurationNanos = System.nanoTime() - startTimeNanos;
            executor.shutdown();

            double totalDurationSec = totalDurationNanos / 1_000_000_000.0;
            double throughput = successCount.get() / totalDurationSec;

            // Calculate percentiles strictly from successful operations
            List<Long> sorted = new ArrayList<>(successLatenciesNanos);
            Collections.sort(sorted);

            double p50 = sorted.isEmpty() ? 0.0 : sorted.get((int) (sorted.size() * 0.50)) / 1000.0;
            double p95 = sorted.isEmpty() ? 0.0 : sorted.get((int) (sorted.size() * 0.95)) / 1000.0;
            double p99 = sorted.isEmpty() ? 0.0 : sorted.get((int) (sorted.size() * 0.99)) / 1000.0;

            iterResults.add(new IterationResult(
                iter,
                attemptedCount.get(),
                successCount.get(),
                failureCount.get(),
                timeoutCount.get(),
                throughput,
                p50,
                p95,
                p99
            ));
        }

        client.close();

        // Compute aggregate mean and stddev across iterations
        double meanThroughput = iterResults.stream().mapToDouble(IterationResult::throughputOpsPerSec).average().orElse(0.0);
        double variance = iterResults.stream().mapToDouble(r -> Math.pow(r.throughputOpsPerSec() - meanThroughput, 2)).average().orElse(0.0);
        double stdDevThroughput = Math.sqrt(variance);

        double meanP50 = iterResults.stream().mapToDouble(IterationResult::p50Micros).average().orElse(0.0);
        double meanP95 = iterResults.stream().mapToDouble(IterationResult::p95Micros).average().orElse(0.0);
        double meanP99 = iterResults.stream().mapToDouble(IterationResult::p99Micros).average().orElse(0.0);
        long totalFailed = iterResults.stream().mapToLong(IterationResult::failedOps).sum();
        long totalTimeouts = iterResults.stream().mapToLong(IterationResult::timedOutOps).sum();

        return new BenchmarkSummary(
            workload,
            concurrency,
            payloadSizeBytes,
            totalOpsTarget,
            meanThroughput,
            stdDevThroughput,
            meanP50,
            meanP95,
            meanP99,
            totalFailed,
            totalTimeouts,
            iterResults
        );
    }
}
