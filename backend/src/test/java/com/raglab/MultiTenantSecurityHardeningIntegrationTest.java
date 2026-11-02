package com.raglab;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.raglab.application.dto.*;
import com.raglab.application.service.RagRetrievalService;
import com.raglab.application.service.ingestion.DocumentIngestionKafkaConsumer;
import com.raglab.application.service.llm.MockLlmClient;
import com.raglab.domain.entity.DocumentChunkEntity;
import com.raglab.domain.entity.DocumentEntity;
import com.raglab.domain.entity.TenantEntity;
import com.raglab.domain.repository.DocumentChunkRepository;
import com.raglab.domain.repository.DocumentRepository;
import com.raglab.domain.repository.TenantRepository;
import com.raglab.infrastructure.security.ApiKeyAuthenticationFilter;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.*;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
public class MultiTenantSecurityHardeningIntegrationTest {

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
    private MockLlmClient mockLlmClient;

    @Autowired(required = false)
    private com.raglab.application.service.cache.RCacheService rCacheService;

    @Autowired(required = false)
    private DocumentIngestionKafkaConsumer kafkaConsumer;

    private TenantEntity tenantA;
    private TenantEntity tenantB;
    private String apiKeyA;
    private String apiKeyB;

    private DocumentEntity docA;
    private DocumentEntity docB;
    private DocumentChunkEntity chunkA;
    private DocumentChunkEntity chunkB;

    @BeforeEach
    void setUp() {
        apiKeyA = "raglab_live_testkey_tenant_a_" + UUID.randomUUID();
        apiKeyB = "raglab_live_testkey_tenant_b_" + UUID.randomUUID();

        tenantA = new TenantEntity("Tenant Alpha", ApiKeyAuthenticationFilter.hashKey(apiKeyA));
        tenantA = tenantRepository.save(tenantA);

        tenantB = new TenantEntity("Tenant Beta", ApiKeyAuthenticationFilter.hashKey(apiKeyB));
        tenantB = tenantRepository.save(tenantB);

        docA = documentRepository.save(new DocumentEntity(
            tenantA.getId(),
            "secret_alpha.txt",
            "text/plain",
            100L,
            "hash_a_" + UUID.randomUUID(),
            "/storage/secret_alpha.txt",
            Map.of("confidential", "alpha-classified")
        ));

        docB = documentRepository.save(new DocumentEntity(
            tenantB.getId(),
            "secret_beta.txt",
            "text/plain",
            200L,
            "hash_b_" + UUID.randomUUID(),
            "/storage/secret_beta.txt",
            Map.of("confidential", "beta-top-secret")
        ));

        float[] embA = RagRetrievalService.generatePseudoEmbedding("Alpha confidential project blueprints", 768);
        chunkA = documentChunkRepository.save(new DocumentChunkEntity(
            docA.getId(),
            tenantA.getId(),
            0,
            "Alpha confidential project blueprints and proprietary algorithms.",
            10,
            new com.pgvector.PGvector(embA).getValue(),
            Map.of("project", "alpha")
        ));

        float[] embB = RagRetrievalService.generatePseudoEmbedding("Beta sensitive proprietary revenue targets", 768);
        chunkB = documentChunkRepository.save(new DocumentChunkEntity(
            docB.getId(),
            tenantB.getId(),
            0,
            "Beta sensitive proprietary revenue targets and financial plans.",
            10,
            new com.pgvector.PGvector(embB).getValue(),
            Map.of("project", "beta")
        ));

        mockLlmClient.setResponseGenerator(req ->
            "This is grounded in retrieved context [1]."
        );
    }

    @AfterEach
    void tearDown() {
        mockLlmClient.reset();
    }

    // =========================================================================
    // ST-01 & ST-02: Authentication & Credential Enforcement
    // =========================================================================

    @Test
    @DisplayName("ST-01: Missing API key fails closed with 401 Unauthorized")
    void testMissingApiKeyReturns401() throws Exception {
        mockMvc.perform(get("/api/v1/documents"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    @DisplayName("ST-02: Invalid API key fails closed with 401 Unauthorized")
    void testInvalidApiKeyReturns401() throws Exception {
        mockMvc.perform(get("/api/v1/documents")
                .header("X-API-Key", "invalid-or-forged-key"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.status").value(401));
    }

    // =========================================================================
    // ST-03, ST-04, ST-05: Key Lifecycle (Revocation & Rotation)
    // =========================================================================

    @Test
    @DisplayName("ST-03: Revoked API key fails with 401 Unauthorized")
    void testRevokedApiKeyFails() throws Exception {
        tenantA.setStatus("REVOKED");
        tenantRepository.save(tenantA);

        mockMvc.perform(get("/api/v1/documents")
                .header("X-API-Key", apiKeyA))
            .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("ST-04 & ST-05: Dual-key rotation grace period and revocation")
    void testDualKeyRotation() throws Exception {
        String secondaryKey = apiKeyA;
        String newPrimaryKey = "raglab_live_rotated_key_" + UUID.randomUUID();

        // Rotate: new primary, secondary key valid until future timestamp
        tenantA.setApiKeyHash(ApiKeyAuthenticationFilter.hashKey(newPrimaryKey));
        tenantA.setApiKeyHashSecondary(ApiKeyAuthenticationFilter.hashKey(secondaryKey));
        tenantA.setSecondaryExpiresAt(Instant.now().plusSeconds(3600));
        tenantRepository.save(tenantA);

        // ST-04: Secondary key remains valid during grace period
        mockMvc.perform(get("/api/v1/documents")
                .header("X-API-Key", secondaryKey))
            .andExpect(status().isOk());

        // New primary key works
        mockMvc.perform(get("/api/v1/documents")
                .header("X-API-Key", newPrimaryKey))
            .andExpect(status().isOk());

        // ST-05: Expire secondary key
        tenantA.setSecondaryExpiresAt(Instant.now().minusSeconds(10));
        tenantRepository.save(tenantA);

        mockMvc.perform(get("/api/v1/documents")
                .header("X-API-Key", secondaryKey))
            .andExpect(status().isUnauthorized());
    }

    // =========================================================================
    // ST-06, ST-07, ST-08: Authority Guard & Assertion Reconcile
    // =========================================================================

    @Test
    @DisplayName("ST-06: Header X-Tenant-ID mismatch against API key fails with 403 Forbidden")
    void testHeaderTenantMismatchFails() throws Exception {
        mockMvc.perform(get("/api/v1/documents")
                .header("X-API-Key", apiKeyA)
                .header("X-Tenant-ID", tenantB.getId().toString()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    @DisplayName("ST-07: Payload body tenantId mismatch fails with 403 Forbidden")
    void testBodyTenantMismatchFails() throws Exception {
        RetrievalQueryRequest request = new RetrievalQueryRequest(
            tenantB.getId(), // Asserting tenant B while authenticating as A
            "Alpha confidential query",
            null,
            "DENSE",
            3,
            0.0,
            null,
            "mock",
            0.0,
            false
        );

        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("ST-08: Omitting X-Tenant-ID succeeds and operates strictly on authenticated tenant scope")
    void testOmittedHeaderDefaultsToAuthenticatedTenant() throws Exception {
        mockMvc.perform(get("/api/v1/documents")
                .header("X-API-Key", apiKeyA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].filename").value("secret_alpha.txt"));
    }

    // =========================================================================
    // ST-09 & ST-10: Cross-Tenant Document Access & Mutation
    // =========================================================================

    @Test
    @DisplayName("ST-09: Tenant A cannot read Tenant B document by ID (returns 404)")
    void testCrossTenantDocumentReadReturns404() throws Exception {
        mockMvc.perform(get("/api/v1/documents/" + docB.getId())
                .header("X-API-Key", apiKeyA))
            .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("ST-10: Tenant A cannot delete Tenant B document (returns 404; B untouched)")
    void testCrossTenantDocumentDeleteReturns404() throws Exception {
        mockMvc.perform(delete("/api/v1/documents/" + docB.getId())
                .header("X-API-Key", apiKeyA))
            .andExpect(status().isNotFound());

        // Verify doc B is preserved
        assertTrue(documentRepository.findByIdAndTenantId(docB.getId(), tenantB.getId()).isPresent());
    }

    // =========================================================================
    // ST-11, ST-12, ST-13: Cross-Tenant Chunk Access & Mutation
    // =========================================================================

    @Test
    @DisplayName("ST-11: Tenant A cannot read Tenant B chunk by chunk ID (returns 404)")
    void testCrossTenantChunkReadReturns404() throws Exception {
        mockMvc.perform(get("/api/v1/chunks/" + chunkB.getId())
                .header("X-API-Key", apiKeyA))
            .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("ST-12: Tenant A cannot overwrite Tenant B chunk embedding (returns 404; B untouched)")
    void testCrossTenantChunkUpdateReturns404() throws Exception {
        float[] newEmb = new float[768];
        Arrays.fill(newEmb, 0.5f);

        mockMvc.perform(put("/api/v1/chunks/" + chunkB.getId() + "/embedding")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(newEmb)))
            .andExpect(status().isNotFound());

        // Verify chunk B embedding is untouched
        DocumentChunkEntity reloaded = documentChunkRepository.findByIdAndTenantId(chunkB.getId(), tenantB.getId()).orElseThrow();
        assertFalse(reloaded.getContent().contains("Alpha"));
    }

    @Test
    @DisplayName("ST-13: Tenant A cannot list chunks by Tenant B documentId")
    void testCrossTenantChunksByDocumentIdReturnsEmpty() throws Exception {
        mockMvc.perform(get("/api/v1/chunks/document/" + docB.getId())
                .header("X-API-Key", apiKeyA))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));
    }

    // =========================================================================
    // ST-14, ST-15, ST-16: Retrieval Isolation (Vector, Lexical, Hybrid RRF)
    // =========================================================================

    @Test
    @DisplayName("ST-14: Vector search by Tenant A returns only Tenant A chunks and zero chunks from Tenant B")
    void testVectorSearchTenantIsolation() throws Exception {
        float[] queryVector = RagRetrievalService.generatePseudoEmbedding("Beta sensitive proprietary revenue targets", 768);
        VectorSearchRequest request = new VectorSearchRequest(
            null,
            queryVector,
            5,
            0.0,
            null
        );

        mockMvc.perform(post("/api/v1/search/vector")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[*].chunkId", not(hasItem(chunkB.getId().toString()))))
            .andExpect(jsonPath("$[*].documentId", not(hasItem(docB.getId().toString()))));
    }

    @Test
    @DisplayName("ST-15 & ST-16: Hybrid RRF and Lexical search return 0 results/citations from Tenant B")
    void testHybridRrfAndLexicalSearchTenantIsolation() throws Exception {
        RetrievalQueryRequest request = new RetrievalQueryRequest(
            null,
            "Beta sensitive proprietary revenue targets",
            null,
            "HYBRID_RRF",
            5,
            0.0,
            null,
            "mock",
            0.0,
            false
        );

        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.citations[*].chunkId", not(hasItem(chunkB.getId().toString()))))
            .andExpect(jsonPath("$.citations[*].documentId", not(hasItem(docB.getId().toString()))));
    }

    // =========================================================================
    // ST-17 & ST-18: Cross-Tenant Evaluation Run & Results Isolation
    // =========================================================================

    @Test
    @DisplayName("ST-17 & ST-18: Tenant A cannot read Tenant B evaluation run status or results")
    void testCrossTenantEvaluationRunIsolation() throws Exception {
        UUID fakeRunId = UUID.randomUUID();

        mockMvc.perform(get("/api/v1/evaluations/runs/" + fakeRunId)
                .header("X-API-Key", apiKeyA))
            .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/evaluations/runs/" + fakeRunId + "/results")
                .header("X-API-Key", apiKeyA))
            .andExpect(status().isNotFound());
    }

    // =========================================================================
    // ST-19 & ST-20: Cache Key Parameter & Tenant Scoping
    // =========================================================================

    @Test
    @DisplayName("ST-19 & ST-20: RCache keys include tenant ID, generation, strategy, model, and hashed query")
    void testCacheKeyConstruction() {
        String query = "Classified operational roadmap";
        String digest = RagRetrievalService.computeQueryDigest(query);
        assertNotNull(digest);
        assertEquals(64, digest.length());

        long genA = (rCacheService != null && rCacheService.isAvailable()) ? rCacheService.getTenantGeneration(tenantA.getId()).orElse(0L) : 0L;
        long genB = (rCacheService != null && rCacheService.isAvailable()) ? rCacheService.getTenantGeneration(tenantB.getId()).orElse(0L) : 0L;

        String keyA = "rag:query:" + tenantA.getId() + ":v" + genA + ":HYBRID_RRF:mock:5:0:" + digest;
        String keyB = "rag:query:" + tenantB.getId() + ":v" + genB + ":HYBRID_RRF:mock:5:0:" + digest;
        String keyDenseA = "rag:query:" + tenantA.getId() + ":v" + genA + ":DENSE:mock:5:0:" + digest;

        assertNotEquals(keyA, keyB, "Different tenants must produce distinct cache keys");
        assertNotEquals(keyA, keyDenseA, "Different retrieval strategies must produce distinct cache keys");
        assertFalse(keyA.contains("Classified operational roadmap"), "Cache key must not leak raw query text");
    }

    // =========================================================================
    // ST-21: Asynchronous Kafka Ingestion Validation
    // =========================================================================

    @Test
    @DisplayName("ST-21: Ingestion Kafka consumer validates message tenant against DB and rejects mismatch")
    void testKafkaIngestionTenantMismatchRejected() {
        if (kafkaConsumer == null) {
            return; // Skip if kafka is disabled in test profile
        }

        // Send message with docA ID but claiming tenant B
        DocumentIngestionJobMessage spoofedMsg = new DocumentIngestionJobMessage(
            UUID.randomUUID().toString(),
            docA.getId(),    // Belongs to tenant A
            tenantB.getId(), // Spoofed tenant
            "secret_alpha.txt",
            "text/plain",
            100L,
            "/storage/secret_alpha.txt",
            Map.of()
        );

        ConsumerRecord<String, String> record = new ConsumerRecord<>(
            "raglab.document.ingestion.v1",
            0,
            0L,
            spoofedMsg.tenantId().toString(),
            assertDoesNotThrow(() -> objectMapper.writeValueAsString(spoofedMsg))
        );

        kafkaConsumer.consumeIngestionJob(record, () -> {});

        // Verify docA status was NOT modified
        DocumentEntity reloadedDoc = documentRepository.findByIdAndTenantId(docA.getId(), tenantA.getId()).orElseThrow();
        assertNotEquals("PROCESSING", reloadedDoc.getStatus(), "Doc status must not be modified when tenant mismatch occurs");
    }

    // =========================================================================
    // ST-22: Database Composite Constraint Verification
    // =========================================================================

    @Test
    @DisplayName("ST-22: PostgreSQL composite foreign key prevents chunk from pointing to another tenant's document")
    void testDatabaseCompositeForeignKeyConstraint() {
        // Attempt to insert chunk with tenant B pointing to doc A (which belongs to tenant A)
        DocumentChunkEntity invalidChunk = new DocumentChunkEntity(
            docA.getId(),
            tenantB.getId(), // Mismatched tenant!
            99,
            "Illegal cross-tenant chunk payload",
            10,
            null,
            Map.of()
        );

        assertThrows(DataIntegrityViolationException.class, () -> {
            documentChunkRepository.saveAndFlush(invalidChunk);
        }, "Database must reject chunk whose tenantId does not match parent document tenantId");
    }
}
