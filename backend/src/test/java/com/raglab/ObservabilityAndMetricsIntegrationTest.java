package com.raglab;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.raglab.application.dto.GenerativeEvaluationRunRequest;
import com.raglab.application.dto.RetrievalQueryRequest;
import com.raglab.application.service.RagRetrievalService;
import com.raglab.application.service.llm.MockLlmClient;
import com.raglab.domain.entity.DocumentChunkEntity;
import com.raglab.domain.entity.DocumentEntity;
import com.raglab.domain.entity.TenantEntity;
import com.raglab.domain.repository.DocumentChunkRepository;
import com.raglab.domain.repository.DocumentRepository;
import com.raglab.domain.repository.TenantRepository;
import com.raglab.infrastructure.security.ApiKeyAuthenticationFilter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.Span;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ObservabilityAndMetricsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private Tracer tracer;

    @Autowired
    private RagRetrievalService ragRetrievalService;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentChunkRepository documentChunkRepository;

    @Autowired
    private MockLlmClient mockLlmClient;

    private UUID tenantId;
    private String apiKey;

    @BeforeEach
    void setUp() {
        apiKey = "telemetry-raw-key-" + UUID.randomUUID();
        TenantEntity t = tenantRepository.save(new TenantEntity("Telemetry Tenant", ApiKeyAuthenticationFilter.hashKey(apiKey)));
        tenantId = t.getId();

        DocumentEntity doc = documentRepository.save(new DocumentEntity(
            tenantId,
            "telemetry_doc.txt",
            "text/plain",
            100L,
            "hash_" + UUID.randomUUID(),
            "/storage/telemetry_doc.txt",
            Map.of()
        ));

        float[] emb = RagRetrievalService.generatePseudoEmbedding("Observability and metrics validation.", 768);
        documentChunkRepository.save(new DocumentChunkEntity(
            doc.getId(),
            tenantId,
            0,
            "RAGLab observability instruments metrics and tracing without high cardinality.",
            10,
            new com.pgvector.PGvector(emb).getValue(),
            Map.of()
        ));

        mockLlmClient.setResponseGenerator(req -> {
            String prompt = req.userPrompt();
            if (prompt != null && prompt.contains("evaluator assessing")) {
                if (prompt.contains("relevance of retrieved document passages")) {
                    return "{\"score\": 0.90, \"rationale\": \"Context directly addresses question facts.\"}";
                } else if (prompt.contains("relevance and completeness of a generated answer")) {
                    return "{\"score\": 0.85, \"rationale\": \"Answer clearly resolves question.\"}";
                } else if (prompt.contains("faithfulness and groundedness")) {
                    return "{\"score\": 0.95, \"rationale\": \"All statements are verified against context.\"}";
                }
            }
            return "RAGLab observability instruments metrics without high cardinality [1].";
        });
    }

    @AfterEach
    void tearDown() {
        mockLlmClient.reset();
    }

    @Test
    @DisplayName("Retrieval and Generation record Prometheus counters, timers, and summaries with bounded labels")
    void testRetrievalAndGenerationMetrics() {
        double initialRetrievals = meterRegistry.find("raglab.retrieval.requests.total")
            .tag("strategy", "DENSE")
            .counter() != null
            ? meterRegistry.find("raglab.retrieval.requests.total").tag("strategy", "DENSE").counter().count()
            : 0.0;

        RetrievalQueryRequest request = new RetrievalQueryRequest(
            tenantId,
            "observability validation query",
            null,
            "DENSE",
            3,
            0.0,
            null,
            "llama3:8b",
            0.0,
            false
        );

        ragRetrievalService.executeQuery(request);

        // Verify retrieval metric increment
        double updatedRetrievals = meterRegistry.find("raglab.retrieval.requests.total")
            .tag("strategy", "DENSE")
            .tag("status", "SUCCESS")
            .counter().count();
        assertEquals(initialRetrievals + 1.0, updatedRetrievals, 0.001);

        // Verify generation metric recorded with normalized model alias
        assertNotNull(meterRegistry.find("raglab.generation.requests.total")
            .tag("model", "llama3")
            .counter());

        // Verify citation verification counts
        assertNotNull(meterRegistry.find("raglab.citations.verifications.total")
            .tag("status", "VERIFIED")
            .counter());

        // Verify that high-cardinality values NEVER exist as tags anywhere in the registry
        meterRegistry.getMeters().forEach(meter -> {
            meter.getId().getTags().forEach(tag -> {
                assertNotEquals(tenantId.toString(), tag.getValue(), "Tenant ID must never be used as a metric tag");
                assertFalse(tag.getValue().contains("observability validation query"), "Raw user query must never be a metric tag");
            });
        });
    }

    @Test
    @DisplayName("Offline evaluation runs record separate evaluation metrics")
    void testEvaluationMetrics() throws Exception {
        GenerativeEvaluationRunRequest request = new GenerativeEvaluationRunRequest(
            "telemetry_eval_v1",
            1,
            "HYBRID_RRF",
            "mock-model",
            3,
            true, // allowMock
            null
        );

        mockMvc.perform(post("/api/v1/evaluations/run-generative")
                .header("X-API-Key", apiKey)
                .header("X-Tenant-ID", tenantId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isOk());

        // Verify evaluation run metric
        assertNotNull(meterRegistry.find("raglab.eval.runs.total")
            .tag("strategy", "HYBRID_RRF")
            .tag("status", "SUCCESS")
            .counter());

        // Verify evaluation case metric
        assertNotNull(meterRegistry.find("raglab.eval.cases.total")
            .tag("evaluator_provider", "mock")
            .tag("status", "SUCCESS")
            .counter());
    }

    @Test
    @DisplayName("RCache circuit breaker gauge reports valid single status integer")
    void testRCacheCircuitBreakerGauge() {
        assertNotNull(meterRegistry.find("raglab.rcache.circuit_breaker.state").gauge());
        double state = meterRegistry.find("raglab.rcache.circuit_breaker.state").gauge().value();
        // 0.0 = CLOSED, 1.0 = HALF_OPEN, 2.0 = OPEN
        assertTrue(state == 0.0 || state == 1.0 || state == 2.0, "Circuit breaker state gauge must be 0, 1, or 2");
    }

    @Test
    @DisplayName("Trace context propagation operates in-process via Tracer")
    void testTraceContextPropagation() {
        assertNotNull(tracer, "OpenTelemetry Tracer bean should be available");

        Span rootSpan = tracer.nextSpan().name("test.root").start();
        try (Tracer.SpanInScope ws = tracer.withSpan(rootSpan)) {
            assertNotNull(tracer.currentSpan());
            String traceId = tracer.currentSpan().context().traceId();
            assertNotNull(traceId);
            assertFalse(traceId.isBlank());

            // Child span should share trace ID
            Span childSpan = tracer.nextSpan().name("test.child").start();
            try (Tracer.SpanInScope childWs = tracer.withSpan(childSpan)) {
                assertEquals(traceId, tracer.currentSpan().context().traceId());
            } finally {
                childSpan.end();
            }
        } finally {
            rootSpan.end();
        }
    }

    @Test
    @DisplayName("Actuator health endpoint is publicly accessible without credentials")
    void testPublicHealthEndpoint() throws Exception {
        mockMvc.perform(get("/actuator/health"))
            .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Actuator prometheus endpoint is restricted by default and requires ACTUATOR_ADMIN")
    void testPrometheusScrapeEndpointSecurity() throws Exception {
        // 1. Unauthenticated request must be denied (401 Unauthorized)
        mockMvc.perform(get("/actuator/prometheus"))
            .andExpect(status().isUnauthorized());

        // 2. Authenticated request with ACTUATOR_ADMIN role succeeds with 200 and returns Prometheus text exposition
        mockMvc.perform(get("/actuator/prometheus")
                .header("Authorization", "Basic " + java.util.Base64.getEncoder().encodeToString("actuator_admin:actuator_secret".getBytes())))
            .andExpect(status().isOk());
    }
}
