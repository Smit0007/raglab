package com.raglab;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pgvector.PGvector;
import com.raglab.application.dto.*;
import com.raglab.application.service.RagRetrievalService;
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

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class HybridRetrievalIntegrationTest {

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

    private UUID tenantA;
    private UUID tenantB;
    private String apiKeyA;
    private String apiKeyB;
    private DocumentEntity docA;
    private DocumentEntity docB;

    @BeforeEach
    void setUp() {
        apiKeyA = "retrieval-key-a-" + UUID.randomUUID();
        apiKeyB = "retrieval-key-b-" + UUID.randomUUID();
        tenantA = tenantRepository.save(new TenantEntity("Tenant A", ApiKeyAuthenticationFilter.hashKey(apiKeyA))).getId();
        tenantB = tenantRepository.save(new TenantEntity("Tenant B", ApiKeyAuthenticationFilter.hashKey(apiKeyB))).getId();

        docA = documentRepository.save(new DocumentEntity(
            tenantA,
            "distributed_systems.txt",
            "text/plain",
            1024L,
            "hash_a_" + UUID.randomUUID(),
            "/storage/distributed_systems.txt",
            Map.of("topic", "systems")
        ));

        docB = documentRepository.save(new DocumentEntity(
            tenantB,
            "private_tenant_b_doc.txt",
            "text/plain",
            1024L,
            "hash_b_" + UUID.randomUUID(),
            "/storage/private_tenant_b_doc.txt",
            Map.of("topic", "secret")
        ));

        // Chunk 1 for Tenant A: Highly relevant lexically and semantically to Raft consensus
        String contentA1 = "The Raft consensus algorithm is designed to be easily understandable and fault-tolerant.";
        float[] embA1 = RagRetrievalService.generatePseudoEmbedding(contentA1, 768);
        documentChunkRepository.save(new DocumentChunkEntity(
            docA.getId(),
            tenantA,
            0,
            contentA1,
            contentA1.split("\\s+").length,
            new PGvector(embA1).getValue(),
            Map.of("page", 1)
        ));

        // Chunk 2 for Tenant A: Mentions Paxos consensus (related semantically and lexically)
        String contentA2 = "Paxos is another consensus protocol that provides state machine replication across distributed nodes.";
        float[] embA2 = RagRetrievalService.generatePseudoEmbedding(contentA2, 768);
        documentChunkRepository.save(new DocumentChunkEntity(
            docA.getId(),
            tenantA,
            1,
            contentA2,
            contentA2.split("\\s+").length,
            new PGvector(embA2).getValue(),
            Map.of("page", 2)
        ));

        // Chunk for Tenant B: Also mentions Raft consensus, but belongs strictly to Tenant B!
        String contentB1 = "Tenant B secret notes on Raft consensus implementation in secure enclaves.";
        float[] embB1 = RagRetrievalService.generatePseudoEmbedding(contentB1, 768);
        documentChunkRepository.save(new DocumentChunkEntity(
            docB.getId(),
            tenantB,
            0,
            contentB1,
            contentB1.split("\\s+").length,
            new PGvector(embB1).getValue(),
            Map.of("page", 1)
        ));
    }

    @Test
    @DisplayName("Strategy DENSE: Returns relevant chunks matching query semantic embedding")
    void testDenseRetrievalStrategy() throws Exception {
        RetrievalQueryRequest request = new RetrievalQueryRequest(
            tenantA,
            "How does Raft algorithm achieve fault tolerance?",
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
            .andExpect(jsonPath("$.answer", containsString("Raft consensus algorithm")))
            .andExpect(jsonPath("$.citations", hasSize(greaterThanOrEqualTo(1))))
            .andExpect(jsonPath("$.citations[0].documentName", is("distributed_systems.txt")))
            // Ensure Tenant B content never leaks to Tenant A
            .andExpect(jsonPath("$.answer", not(containsString("Tenant B secret"))));
    }

    @Test
    @DisplayName("Strategy LEXICAL: Performs tsvector full-text search using plainto_tsquery")
    void testLexicalRetrievalStrategy() throws Exception {
        RetrievalQueryRequest request = new RetrievalQueryRequest(
            tenantA,
            "Paxos protocol state machine",
            null,
            "LEXICAL",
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
            .andExpect(jsonPath("$.answer", containsString("Paxos is another consensus protocol")))
            .andExpect(jsonPath("$.citations", hasSize(greaterThanOrEqualTo(1))))
            .andExpect(jsonPath("$.citations[0].documentName", is("distributed_systems.txt")))
            .andExpect(jsonPath("$.answer", not(containsString("Tenant B secret"))));
    }

    @Test
    @DisplayName("Strategy HYBRID_RRF: Combines dense and lexical branches with RRF score")
    void testHybridRrfRetrievalStrategy() throws Exception {
        RetrievalQueryRequest request = new RetrievalQueryRequest(
            tenantA,
            "Raft consensus understandable",
            null,
            "HYBRID_RRF",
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
            .andExpect(jsonPath("$.answer", containsString("Raft consensus algorithm")))
            .andExpect(jsonPath("$.citations", hasSize(greaterThanOrEqualTo(1))))
            .andExpect(jsonPath("$.citations[0].documentName", is("distributed_systems.txt")))
            .andExpect(jsonPath("$.citations[0].score").isNumber())
            // Strictly enforce tenant isolation across hybrid fusion
            .andExpect(jsonPath("$.answer", not(containsString("Tenant B secret"))));
    }

    @Test
    @DisplayName("Tenant Isolation: Tenant B query should never retrieve Tenant A chunks")
    void testTenantIsolationAcrossRetrieval() throws Exception {
        // Query for terms that exist ONLY in Tenant A's document ("understandable")
        RetrievalQueryRequest request = new RetrievalQueryRequest(
            tenantB,
            "Raft consensus understandable",
            null,
            "HYBRID_RRF",
            5,
            0.0,
            null,
            null,
            null,
            false
        );

        // Verify that any results returned belong strictly to Tenant B and never to Tenant A
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyB)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.answer", not(containsString("The Raft consensus algorithm is designed to be easily understandable"))))
            .andExpect(jsonPath("$.answer", not(containsString("distributed_systems.txt"))));
    }
}
