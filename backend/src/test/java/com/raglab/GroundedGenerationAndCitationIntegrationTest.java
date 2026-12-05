package com.raglab;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pgvector.PGvector;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@org.springframework.test.context.TestPropertySource(properties = "raglab.gemini.api-key=")
class GroundedGenerationAndCitationIntegrationTest {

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

    private UUID tenantA;
    private UUID tenantB;
    private String apiKeyA;
    private String apiKeyB;
    private DocumentEntity docA;

    @BeforeEach
    void setUp() {
        mockLlmClient.reset();

        apiKeyA = "grounded-key-a-" + UUID.randomUUID();
        apiKeyB = "grounded-key-b-" + UUID.randomUUID();
        tenantA = tenantRepository.save(new TenantEntity("Tenant A", ApiKeyAuthenticationFilter.hashKey(apiKeyA))).getId();
        tenantB = tenantRepository.save(new TenantEntity("Tenant B", ApiKeyAuthenticationFilter.hashKey(apiKeyB))).getId();

        docA = documentRepository.save(new DocumentEntity(
            tenantA,
            "architecture_guide.md",
            "text/markdown",
            2048L,
            "hash_" + UUID.randomUUID(),
            "/storage/architecture_guide.md",
            Map.of("category", "engineering")
        ));

        // Chunk 1: Mentions PostgreSQL and HNSW indexing
        String text1 = "PostgreSQL pgvector extension enables fast approximate nearest neighbor search using HNSW graphs.";
        float[] v1 = RagRetrievalService.generatePseudoEmbedding(text1, 768);
        documentChunkRepository.save(new DocumentChunkEntity(
            docA.getId(),
            tenantA,
            0,
            text1,
            text1.split("\\s+").length,
            new PGvector(v1).getValue(),
            Map.of("page", 1)
        ));

        // Chunk 2: Mentions RCache custom memory datastore
        String text2 = "RCache is a custom in-memory key-value store engineered with a custom protocol and zero Redis dependencies.";
        float[] v2 = RagRetrievalService.generatePseudoEmbedding(text2, 768);
        documentChunkRepository.save(new DocumentChunkEntity(
            docA.getId(),
            tenantA,
            1,
            text2,
            text2.split("\\s+").length,
            new PGvector(v2).getValue(),
            Map.of("page", 2)
        ));
    }

    @org.junit.jupiter.api.AfterEach
    void tearDown() {
        mockLlmClient.reset();
        if (tenantA != null) {
            tenantRepository.deleteById(tenantA);
        }
        if (tenantB != null) {
            tenantRepository.deleteById(tenantB);
        }
    }

    @Test
    @DisplayName("End-to-End Grounded Answer: Synthesizes response citing source [1] with claim verification")
    void testGroundedAnswerWithValidCitations() throws Exception {
        mockLlmClient.setResponseGenerator(req ->
            "pgvector enables fast nearest neighbor search using HNSW graphs [1]."
        );

        RetrievalQueryRequest request = new RetrievalQueryRequest(
            tenantA,
            "How does pgvector support search?",
            null,
            "DENSE",
            5,
            0.0,
            null,
            null,
            null,
            false
        );

        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.answer", containsString("pgvector enables fast nearest neighbor search")))
            .andExpect(jsonPath("$.citations", hasSize(1)))
            .andExpect(jsonPath("$.citations[0].citationIndex", is(1)))
            .andExpect(jsonPath("$.citations[0].documentName", is("architecture_guide.md")))
            .andExpect(jsonPath("$.citations[0].pageNumber", is(1)))
            .andExpect(jsonPath("$.executionMetrics.allClaimsGrounded", is(true)))
            .andExpect(jsonPath("$.executionMetrics.verifiedClaims", is(1)))
            .andExpect(jsonPath("$.executionMetrics.unverifiedClaims", is(0)));
    }

    @Test
    @DisplayName("End-to-End Hallucination Detection: Flags out-of-range citations [99] and unverified claims")
    void testDetectOutOfRangeCitationAndUnverifiedClaim() throws Exception {
        mockLlmClient.setResponseGenerator(req ->
            "Quantum teleportation communicates faster than light [99]."
        );

        RetrievalQueryRequest request = new RetrievalQueryRequest(
            tenantA,
            "Explain quantum teleportation",
            null,
            "DENSE",
            5,
            0.0,
            null,
            null,
            null,
            false
        );

        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.citations", hasSize(0))) // Out of range citation [99] rejected
            .andExpect(jsonPath("$.executionMetrics.allClaimsGrounded", is(false)))
            .andExpect(jsonPath("$.executionMetrics.unverifiedClaims", is(1)))
            .andExpect(jsonPath("$.executionMetrics.outOfRangeCitations[0]", is(99)));
    }

    @Test
    @DisplayName("Insufficient Evidence: Returns standard insufficient evidence phrase when no context retrieved")
    void testInsufficientEvidenceBehavior() throws Exception {
        RetrievalQueryRequest request = new RetrievalQueryRequest(
            tenantB, // Tenant B has no documents
            "Tell me about RCache architecture",
            null,
            "DENSE",
            5,
            0.0,
            null,
            null,
            null,
            false
        );

        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyB)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.answer", containsString("The provided documents do not contain sufficient information")))
            .andExpect(jsonPath("$.citations", hasSize(0)));
    }
}

