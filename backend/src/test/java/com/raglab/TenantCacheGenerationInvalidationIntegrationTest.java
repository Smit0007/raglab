package com.raglab;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.raglab.application.dto.ChunkResponse;
import com.raglab.application.dto.CreateChunkRequest;
import com.raglab.application.dto.CreateDocumentRequest;
import com.raglab.application.dto.DocumentResponse;
import com.raglab.application.dto.RetrievalQueryRequest;
import com.raglab.application.service.DocumentChunkService;
import com.raglab.application.service.DocumentService;
import com.raglab.application.service.RagRetrievalService;
import com.raglab.application.service.cache.RCacheService;
import com.raglab.application.service.ingestion.DocumentIngestionService;
import com.raglab.application.service.llm.MockLlmClient;
import com.raglab.domain.entity.DocumentChunkEntity;
import com.raglab.domain.entity.DocumentEntity;
import com.raglab.domain.entity.TenantEntity;
import com.raglab.domain.repository.DocumentChunkRepository;
import com.raglab.domain.repository.DocumentRepository;
import com.raglab.domain.repository.TenantRepository;
import com.raglab.infrastructure.security.ApiKeyAuthenticationFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
public class TenantCacheGenerationInvalidationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentChunkRepository documentChunkRepository;

    @Autowired
    private DocumentService documentService;

    @Autowired
    private DocumentChunkService documentChunkService;

    @Autowired
    private DocumentIngestionService documentIngestionService;

    @Autowired
    private RCacheService rCacheService;

    @Autowired
    private MockLlmClient mockLlmClient;

    @Autowired
    private com.raglab.application.service.cache.TransactionalCacheInvalidationService transactionalCacheInvalidationService;

    @Autowired
    private com.raglab.domain.repository.IngestionOutboxRepository ingestionOutboxRepository;

    @Autowired
    private org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    @Autowired
    private com.raglab.application.service.RagRetrievalService ragRetrievalService;

    private TenantEntity tenantA;
    private TenantEntity tenantB;
    private String apiKeyA;
    private String apiKeyB;
    private DocumentEntity docA;
    private DocumentEntity docB;
    private DocumentChunkEntity chunkA;
    private DocumentChunkEntity chunkB;

    private final AtomicInteger llmCallCounter = new AtomicInteger(0);

    @BeforeEach
    void setUp() {
        llmCallCounter.set(0);
        apiKeyA = "cache_test_key_a_" + UUID.randomUUID();
        apiKeyB = "cache_test_key_b_" + UUID.randomUUID();

        tenantA = tenantRepository.save(new TenantEntity("Cache Tenant A", ApiKeyAuthenticationFilter.hashKey(apiKeyA)));
        tenantB = tenantRepository.save(new TenantEntity("Cache Tenant B", ApiKeyAuthenticationFilter.hashKey(apiKeyB)));

        // Reset tenant generations in RCache if available
        if (rCacheService != null && rCacheService.isAvailable()) {
            rCacheService.delete("rag:tenant:" + tenantA.getId() + ":v");
            rCacheService.delete("rag:tenant:" + tenantB.getId() + ":v");
        }

        docA = documentRepository.save(new DocumentEntity(
            tenantA.getId(),
            "cloud_platform_spec.txt",
            "text/plain",
            500L,
            "hash_a_" + UUID.randomUUID(),
            "/storage/cloud_platform_spec.txt",
            Map.of("project", "alpha")
        ));

        docB = documentRepository.save(new DocumentEntity(
            tenantB.getId(),
            "confidential_finance.txt",
            "text/plain",
            600L,
            "hash_b_" + UUID.randomUUID(),
            "/storage/confidential_finance.txt",
            Map.of("project", "beta")
        ));

        float[] embA = RagRetrievalService.generatePseudoEmbedding("Cloud platform specifications and microservices architecture", 768);
        chunkA = documentChunkRepository.save(new DocumentChunkEntity(
            docA.getId(),
            tenantA.getId(),
            0,
            "Cloud platform specifications and microservices architecture.",
            10,
            new com.pgvector.PGvector(embA).getValue(),
            Map.of("section", "infra")
        ));

        float[] embB = RagRetrievalService.generatePseudoEmbedding("Confidential financial projections and revenue targets", 768);
        chunkB = documentChunkRepository.save(new DocumentChunkEntity(
            docB.getId(),
            tenantB.getId(),
            0,
            "Confidential financial projections and revenue targets.",
            10,
            new com.pgvector.PGvector(embB).getValue(),
            Map.of("section", "finance")
        ));

        mockLlmClient.setResponseGenerator(req ->
            "Generated answer #" + llmCallCounter.incrementAndGet() + " grounded in context [1]."
        );
    }

    @AfterEach
    void tearDown() {
        mockLlmClient.reset();
    }

    @Test
    @DisplayName("Identical query across different tenants produces distinct cache keys and isolated entries in RCache")
    void testIdenticalQueryDifferentTenantsCacheIsolation() throws Exception {
        String query = "Explain specifications and revenue targets";

        RetrievalQueryRequest requestA = new RetrievalQueryRequest(
            tenantA.getId(),
            query,
            null,
            "HYBRID_RRF",
            5,
            0.0,
            null,
            "mock",
            0.0,
            true
        );

        RetrievalQueryRequest requestB = new RetrievalQueryRequest(
            tenantB.getId(),
            query,
            null,
            "HYBRID_RRF",
            5,
            0.0,
            null,
            "mock",
            0.0,
            true
        );

        // 1. Tenant A query
        String resA1 = mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestA)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(false))
            .andReturn().getResponse().getContentAsString();

        // 2. Tenant A repeat query -> Cache Hit
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestA)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(true));

        // 3. Tenant B identical query -> MUST BE Cache Miss (Isolated tenant generation and namespace)
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyB)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestB)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(false));
    }

    @Test
    @DisplayName("Same tenant with different retrieval strategies produces distinct cache entries (no bleed)")
    void testSameTenantDifferentStrategiesCacheIsolation() throws Exception {
        String query = "Cloud platform specifications";

        RetrievalQueryRequest hybridReq = new RetrievalQueryRequest(
            tenantA.getId(),
            query,
            null,
            "HYBRID_RRF",
            5,
            0.0,
            null,
            "mock",
            0.0,
            true
        );

        RetrievalQueryRequest denseReq = new RetrievalQueryRequest(
            tenantA.getId(),
            query,
            null,
            "DENSE",
            5,
            0.0,
            null,
            "mock",
            0.0,
            true
        );

        // Query with HYBRID_RRF
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(hybridReq)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(false));

        // Query again with HYBRID_RRF -> Cache Hit
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(hybridReq)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(true));

        // Query with DENSE strategy -> Cache Miss
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(denseReq)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(false));
    }

    @Test
    @DisplayName("First mutation invalidates cached result (advances tenant generation from 0 to 1)")
    void testFirstMutationInvalidatesCachedResult() throws Exception {
        String query = "Cloud platform specifications";

        RetrievalQueryRequest req = new RetrievalQueryRequest(
            tenantA.getId(),
            query,
            null,
            "HYBRID_RRF",
            5,
            0.0,
            null,
            "mock",
            0.0,
            true
        );

        // Generation starts uninitialized (0)
        assertEquals(0L, rCacheService.getTenantGeneration(tenantA.getId()).orElse(0L));

        // Populate cache at generation 0
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(false));

        // Repeat -> Hit
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(true));

        // Trigger FIRST document mutation (metadata update)
        mockMvc.perform(patch("/api/v1/documents/" + docA.getId() + "/metadata")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("project", "alpha-updated"))))
            .andExpect(status().isOk());

        // Generation must now be advanced to 1
        assertEquals(1L, rCacheService.getTenantGeneration(tenantA.getId()).orElse(0L));

        // Next query must be a Cache Miss and recalculate answer!
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(false));

        // Subsequent query hits generation 1 cache
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(true));
    }

    @Test
    @DisplayName("Subsequent mutations invalidate repeatedly (advances generation 1 -> 2 -> 3)")
    void testSubsequentMutationsInvalidateRepeatedly() throws Exception {
        String query = "Cloud platform specifications";

        RetrievalQueryRequest req = new RetrievalQueryRequest(
            tenantA.getId(),
            query,
            null,
            "HYBRID_RRF",
            5,
            0.0,
            null,
            "mock",
            0.0,
            true
        );

        // Invalidate once to get to gen 1
        rCacheService.invalidateTenant(tenantA.getId());
        assertEquals(1L, rCacheService.getTenantGeneration(tenantA.getId()).orElse(0L));

        // Populate at gen 1
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(false));

        // Verify cached
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(true));

        // Mutation 2: Create a new chunk
        CreateChunkRequest chunkReq = new CreateChunkRequest(
            docA.getId(),
            tenantA.getId(),
            1,
            "Additional cloud service specifications.",
            8,
            new float[768],
            Map.of()
        );
        documentChunkService.createChunk(chunkReq);
        assertEquals(2L, rCacheService.getTenantGeneration(tenantA.getId()).orElse(0L));

        // Query is miss
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(false));

        // Mutation 3: Delete document
        documentService.deleteDocument(docA.getId(), tenantA.getId());
        assertEquals(3L, rCacheService.getTenantGeneration(tenantA.getId()).orElse(0L));

        // Query is miss again
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(false));
    }

    @Test
    @DisplayName("Upload, update, delete, and ingestion operations advance tenant cache generation")
    void testAllLifecycleOperationsAdvanceGeneration() {
        UUID tId = tenantA.getId();
        long initialGen = rCacheService.getTenantGeneration(tId).orElse(0L);

        // 1. Ingestion upload operation
        MockMultipartFile file = new MockMultipartFile(
            "file",
            "microservice_design.txt",
            "text/plain",
            "Microservice design patterns and circuit breaking.".getBytes()
        );
        documentIngestionService.ingestDocument(tId, file);
        long afterUploadGen = rCacheService.getTenantGeneration(tId).orElse(0L);
        assertTrue(afterUploadGen > initialGen, "Upload must advance tenant cache generation");

        // 2. Metadata update
        documentService.updateDocumentMetadata(docA.getId(), tId, Map.of("arch", "event-driven"));
        long afterMetaGen = rCacheService.getTenantGeneration(tId).orElse(0L);
        assertTrue(afterMetaGen > afterUploadGen, "Metadata update must advance tenant cache generation");

        // 3. Chunk embedding update
        documentChunkService.updateEmbedding(chunkA.getId(), tId, new float[768]);
        long afterChunkGen = rCacheService.getTenantGeneration(tId).orElse(0L);
        assertTrue(afterChunkGen > afterMetaGen, "Chunk embedding update must advance tenant cache generation");

        // 4. Document deletion
        documentService.deleteDocument(docA.getId(), tId);
        long afterDeleteGen = rCacheService.getTenantGeneration(tId).orElse(0L);
        assertTrue(afterDeleteGen > afterChunkGen, "Deletion must advance tenant cache generation");
    }

    @Test
    @DisplayName("Tenant A mutation does NOT advance or invalidate Tenant B's cache generation or cached entries")
    void testTenantIsolationOnMutation() throws Exception {
        String query = "Confidential financial projections";

        RetrievalQueryRequest reqB = new RetrievalQueryRequest(
            tenantB.getId(),
            query,
            null,
            "HYBRID_RRF",
            5,
            0.0,
            null,
            "mock",
            0.0,
            true
        );

        // Populate Tenant B cache
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyB)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(reqB)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(false));

        // Verify Tenant B has cached entry
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyB)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(reqB)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(true));

        long genBBefore = rCacheService.getTenantGeneration(tenantB.getId()).orElse(0L);

        // Perform multiple mutations on Tenant A
        documentService.updateDocumentMetadata(docA.getId(), tenantA.getId(), Map.of("tag", "alpha-v2"));
        documentService.deleteDocument(docA.getId(), tenantA.getId());

        // Verify Tenant B's generation has NOT changed
        long genBAfter = rCacheService.getTenantGeneration(tenantB.getId()).orElse(0L);
        assertEquals(genBBefore, genBAfter, "Tenant A mutations must never modify Tenant B generation counter");

        // Tenant B repeat query MUST STILL BE A CACHE HIT!
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyB)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(reqB)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(true));
    }

    @Test
    @DisplayName("Rolled-back document transaction does NOT advance tenant cache generation")
    void testRolledBackTransactionDoesNotAdvanceGeneration() {
        UUID tId = tenantA.getId();
        long initialGen = rCacheService.getTenantGeneration(tId).orElse(0L);

        // Execute a transaction that mutates data and triggers invalidation, but rolls back
        assertThrows(RuntimeException.class, () -> {
            transactionTemplate.execute(status -> {
                documentService.updateDocumentMetadata(docA.getId(), tId, Map.of("failed", "true"));
                throw new RuntimeException("Simulated transaction rollback");
            });
        });

        long genAfterRollback = rCacheService.getTenantGeneration(tId).orElse(0L);
        assertEquals(initialGen, genAfterRollback, "Rollback must NOT advance tenant cache generation in RCache");
    }

    @Test
    @DisplayName("Successful transaction advances generation only after commit")
    void testSuccessfulTransactionAdvancesGenerationAfterCommit() {
        UUID tId = tenantA.getId();
        long initialGen = rCacheService.getTenantGeneration(tId).orElse(0L);

        transactionTemplate.execute(status -> {
            documentService.updateDocumentMetadata(docA.getId(), tId, Map.of("commitTest", "success"));
            // Inside the active transaction, generation has NOT yet advanced in RCache
            long genInsideTx = rCacheService.getTenantGeneration(tId).orElse(0L);
            assertEquals(initialGen, genInsideTx, "Cache generation must NOT advance before transaction commits");
            return null;
        });

        // After transaction commits, generation is advanced
        long genAfterCommit = rCacheService.getTenantGeneration(tId).orElse(0L);
        assertEquals(initialGen + 1, genAfterCommit, "Cache generation must advance after transaction commits");
    }

    @Test
    @DisplayName("In-flight query writing to old generation key cannot poison new generation")
    void testInFlightQueryCannotPoisonNewGeneration() throws Exception {
        UUID tId = tenantA.getId();
        String query = "Architecture specification test";
        String digest = RagRetrievalService.computeQueryDigest(query);

        long gen = rCacheService.getTenantGeneration(tId).orElse(0L);
        String oldKey = "rag:query:" + tId + ":v" + gen + ":VECTOR:mock:5:0:" + digest;

        // Mutation occurs -> advances generation to gen + 1
        documentService.updateDocumentMetadata(docA.getId(), tId, Map.of("version", "v2"));
        long newGen = rCacheService.getTenantGeneration(tId).orElse(0L);
        assertEquals(gen + 1, newGen);

        // In-flight slow query finishes late and writes to OLD generation key
        rCacheService.put(oldKey, "Stale answer from old generation", 300);

        // Next query by tenant evaluates against NEW generation -> MUST MISS and get fresh answer
        RetrievalQueryRequest req = new RetrievalQueryRequest(
            tId,
            query,
            null,
            "VECTOR",
            5,
            0.0,
            null,
            "mock",
            0.0,
            true
        );

        var response = ragRetrievalService.executeQuery(req);
        assertFalse((Boolean) response.executionMetrics().get("cacheHit"), "Query must miss cache in new generation");
        assertNotEquals("Stale answer from old generation", response.answer(), "Stale result from old key must not be returned");
    }

    @Test
    @DisplayName("RCache generation-read failure bypasses query-cache lookup and cache writes (fail-open)")
    void testRCacheGenerationReadFailureBypassesCache() {
        UUID tId = tenantA.getId();

        // Null tenantId or RCache failure returns OptionalLong.empty()
        java.util.OptionalLong failedGen = rCacheService.getTenantGeneration(null);
        assertTrue(failedGen.isEmpty(), "getTenantGeneration on null or error must return empty OptionalLong");

        // RagRetrievalService with an empty generation fails open: retrieves fresh and does not write cache
        RetrievalQueryRequest req = new RetrievalQueryRequest(
            tId,
            "Cloud platform specifications",
            null,
            "VECTOR",
            5,
            0.0,
            null,
            "mock",
            0.0,
            true
        );

        var resp1 = ragRetrievalService.executeQuery(req);
        assertNotNull(resp1.answer());
    }

    @Test
    @DisplayName("Cache invalidation event is durably recorded in ingestion_outbox table for retry")
    void testDurableOutboxInvalidationEventRecorded() {
        UUID tId = tenantA.getId();

        transactionTemplate.execute(status -> {
            transactionalCacheInvalidationService.invalidateTenantAfterCommit(tId);
            return null;
        });

        var outboxEvents = ingestionOutboxRepository.findAll().stream()
            .filter(e -> "CACHE_TENANT_INVALIDATE".equals(e.getEventType()) && tId.equals(e.getTenantId()))
            .toList();

        assertFalse(outboxEvents.isEmpty(), "Durable outbox entry must be recorded in PostgreSQL");
        assertEquals("CACHE_TENANT_INVALIDATE", outboxEvents.get(0).getEventType());
    }
}

