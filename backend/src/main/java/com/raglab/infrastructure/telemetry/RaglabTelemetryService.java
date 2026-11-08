package com.raglab.infrastructure.telemetry;

import io.micrometer.core.instrument.*;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.Span;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Central telemetry service for RAGLab.
 * Manages Prometheus metrics with strict cardinality controls and OpenTelemetry distributed tracing spans.
 */
@Service
public class RaglabTelemetryService {

    private final MeterRegistry meterRegistry;
    private final Tracer tracer;

    public RaglabTelemetryService(MeterRegistry meterRegistry, Tracer tracer) {
        this.meterRegistry = meterRegistry;
        this.tracer = tracer;
    }

    public MeterRegistry getMeterRegistry() {
        return meterRegistry;
    }

    public Tracer getTracer() {
        return tracer;
    }

    // ==========================================
    // 1. Retrieval Telemetry
    // ==========================================

    public void recordRetrieval(String strategy, String status, long durationMs, int resultCount) {
        String boundedStrategy = normalizeStrategy(strategy);
        String boundedStatus = normalizeStatus(status);

        meterRegistry.counter("raglab.retrieval.requests.total",
            "strategy", boundedStrategy,
            "status", boundedStatus
        ).increment();

        meterRegistry.timer("raglab.retrieval.latency.seconds",
            "strategy", boundedStrategy,
            "status", boundedStatus
        ).record(durationMs, TimeUnit.MILLISECONDS);

        DistributionSummary.builder("raglab.retrieval.results.count")
            .description("Count of retrieved candidate chunks")
            .tags("strategy", boundedStrategy)
            .register(meterRegistry)
            .record(resultCount);
    }

    // ==========================================
    // 2. Generation Telemetry
    // ==========================================

    public void recordGeneration(String model, String status, long durationMs, int promptTokens, int completionTokens) {
        String boundedModel = normalizeModel(model);
        String boundedStatus = normalizeStatus(status);

        meterRegistry.counter("raglab.generation.requests.total",
            "model", boundedModel,
            "status", boundedStatus
        ).increment();

        meterRegistry.timer("raglab.generation.latency.seconds",
            "model", boundedModel,
            "status", boundedStatus
        ).record(durationMs, TimeUnit.MILLISECONDS);

        if (promptTokens > 0) {
            meterRegistry.counter("raglab.generation.tokens.total",
                "model", boundedModel,
                "token_type", "PROMPT"
            ).increment(promptTokens);
        }
        if (completionTokens > 0) {
            meterRegistry.counter("raglab.generation.tokens.total",
                "model", boundedModel,
                "token_type", "COMPLETION"
            ).increment(completionTokens);
        }
    }

    // ==========================================
    // 3. Citation Verification Telemetry
    // ==========================================

    public void recordCitationClaims(int totalSentences, int totalClaimsWithCitations) {
        meterRegistry.counter("raglab.citations.claims.total", "has_citations", "true")
            .increment(totalClaimsWithCitations);
        int withoutCitations = Math.max(0, totalSentences - totalClaimsWithCitations);
        meterRegistry.counter("raglab.citations.claims.total", "has_citations", "false")
            .increment(withoutCitations);
    }

    public void recordCitationVerifications(int verified, int unverified, int outOfRange) {
        if (verified > 0) {
            meterRegistry.counter("raglab.citations.verifications.total", "status", "VERIFIED")
                .increment(verified);
        }
        if (unverified > 0) {
            meterRegistry.counter("raglab.citations.verifications.total", "status", "UNVERIFIED")
                .increment(unverified);
        }
        if (outOfRange > 0) {
            meterRegistry.counter("raglab.citations.verifications.total", "status", "OUT_OF_RANGE")
                .increment(outOfRange);
        }
    }

    public void recordCitationVerificationDuration(long durationMs, String status) {
        meterRegistry.timer("raglab.citations.verification.latency.seconds",
            "status", normalizeStatus(status)
        ).record(durationMs, TimeUnit.MILLISECONDS);
    }

    // ==========================================
    // 4. Offline Evaluation Telemetry
    // ==========================================

    public void recordEvaluationRun(String status, String strategy) {
        meterRegistry.counter("raglab.eval.runs.total",
            "status", normalizeStatus(status),
            "strategy", normalizeStrategy(strategy)
        ).increment();
    }

    public void recordEvaluationCase(String status, String provider) {
        String boundedProvider = (provider != null && provider.equalsIgnoreCase("mock")) ? "mock" : "ollama";
        meterRegistry.counter("raglab.eval.cases.total",
            "status", normalizeStatus(status),
            "evaluator_provider", boundedProvider
        ).increment();
    }

    public void recordMetricEvaluation(String metricName, String status, long durationMs) {
        meterRegistry.timer("raglab.eval.metric.latency.seconds",
            "metric_name", (metricName != null) ? metricName.toLowerCase() : "unknown",
            "status", normalizeStatus(status)
        ).record(durationMs, TimeUnit.MILLISECONDS);
    }

    // ==========================================
    // 5. RCache Datastore Telemetry
    // ==========================================

    public void recordRCacheOperation(String operation, String status, long durationMs) {
        String boundedOp = (operation != null) ? operation.toUpperCase() : "UNKNOWN";
        String boundedStatus = normalizeStatus(status);

        meterRegistry.counter("raglab.rcache.operations.total",
            "operation", boundedOp,
            "status", boundedStatus
        ).increment();

        meterRegistry.timer("raglab.rcache.latency.seconds",
            "operation", boundedOp
        ).record(durationMs, TimeUnit.MILLISECONDS);
    }

    public void recordCacheAccess(String cacheName, boolean hit) {
        meterRegistry.counter("raglab.rcache.cache.access.total",
            "cache_name", (cacheName != null) ? cacheName : "query_cache",
            "result", hit ? "HIT" : "MISS"
        ).increment();
    }

    // ==========================================
    // 6. OpenTelemetry Distributed Tracing Helper
    // ==========================================

    public <T> T inSpan(String spanName, Supplier<T> action) {
        if (tracer == null) {
            return action.get();
        }
        Span span = tracer.nextSpan().name(spanName).start();
        try (Tracer.SpanInScope ws = tracer.withSpan(span)) {
            return action.get();
        } catch (Exception e) {
            span.error(e);
            throw e;
        } finally {
            span.end();
        }
    }

    public void inSpan(String spanName, Runnable action) {
        inSpan(spanName, () -> {
            action.run();
            return null;
        });
    }

    // ==========================================
    // 7. Normalization Helpers (Strict Cardinality)
    // ==========================================

    public static String normalizeStrategy(String strategy) {
        if (strategy == null || strategy.isBlank()) return "DENSE";
        String s = strategy.trim().toUpperCase();
        return switch (s) {
            case "VECTOR", "DENSE" -> "DENSE";
            case "LEXICAL" -> "LEXICAL";
            case "HYBRID", "HYBRID_RRF" -> "HYBRID_RRF";
            default -> "OTHER";
        };
    }

    public static String normalizeModel(String model) {
        if (model == null || model.isBlank()) return "default";
        String m = model.trim().toLowerCase();
        if (m.contains("mock")) return "mock";
        if (m.contains("llama3") || m.contains("llama-3")) return "llama3";
        if (m.contains("mistral")) return "mistral";
        if (m.contains("qwen")) return "qwen";
        if (m.contains("evaluator")) return "evaluator-model";
        return "other";
    }

    public static String normalizeStatus(String status) {
        if (status == null || status.isBlank()) return "UNKNOWN";
        String s = status.trim().toUpperCase();
        if (s.contains("SUCCESS") || s.equals("COMPLETED")) return "SUCCESS";
        if (s.contains("PARTIAL")) return "PARTIAL_FAILURE";
        if (s.contains("FAIL") || s.contains("ERROR")) return "FAILURE";
        if (s.contains("TIMEOUT")) return "TIMEOUT";
        return s;
    }
}

