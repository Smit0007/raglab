package com.raglab;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.raglab.application.dto.CitationResponse;
import com.raglab.application.dto.RetrievalQueryRequest;
import com.raglab.application.dto.RetrievalQueryResponse;
import com.raglab.application.service.RagRetrievalService;
import com.raglab.application.service.cache.RCacheService;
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
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
public class CitationAndCacheIntegrityIntegrationTest {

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
    private RCacheService rCacheService;

    @Autowired
    private RagRetrievalService ragRetrievalService;

    @Autowired
    private MockLlmClient mockLlmClient;

    private TenantEntity tenantA;
    private TenantEntity tenantB;
    private String apiKeyA;
    private String apiKeyB;
    private DocumentChunkEntity chunkA;

    @BeforeEach
    void setUp() {
        apiKeyA = "cit-key-a-" + UUID.randomUUID();
        apiKeyB = "cit-key-b-" + UUID.randomUUID();

        tenantA = tenantRepository.save(new TenantEntity("Tenant Cit A", ApiKeyAuthenticationFilter.hashKey(apiKeyA)));
        tenantB = tenantRepository.save(new TenantEntity("Tenant Cit B", ApiKeyAuthenticationFilter.hashKey(apiKeyB)));

        DocumentEntity docA = documentRepository.save(new DocumentEntity(
            tenantA.getId(),
            "citation_test_doc.txt",
            "text/plain",
            1024L,
            "hash_cit_" + UUID.randomUUID(),
            "/storage/citation_test_doc.txt",
            Map.of("category", "citation-test")
        ));

        float[] emb = RagRetrievalService.generatePseudoEmbedding("Citation verification target content for chunk UUID integrity test", 768);
        chunkA = documentChunkRepository.save(new DocumentChunkEntity(
            docA.getId(),
            tenantA.getId(),
            0,
            "Citation verification target content for chunk UUID integrity test.",
            12,
            new com.pgvector.PGvector(emb).getValue(),
            Map.of("page", 1, "section", "citation-intro")
        ));

        mockLlmClient.setResponseGenerator(req ->
            "Citation verification target content for chunk UUID integrity test [1]."
        );
    }

    @AfterEach
    void tearDown() {
        mockLlmClient.reset();
    }

    @Test
    @DisplayName("Verify complete Chunk UUID lifecycle and citation preservation on RCache cache hit")
    void testChunkUuidPreservedAcrossCacheHit() throws Exception {
        RetrievalQueryRequest request = new RetrievalQueryRequest(
            tenantA.getId(),
            "Citation verification target content",
            null,
            "VECTOR",
            5,
            0.0,
            null,
            "mock",
            0.0,
            true // Cache enabled
        );

        // 1. Initial invocation -> Cache Miss, citations populated from pgvector
        String response1Json = mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(false))
            .andExpect(jsonPath("$.citations", hasSize(1)))
            .andExpect(jsonPath("$.citations[0].chunkId").value(chunkA.getId().toString()))
            .andReturn().getResponse().getContentAsString();

        RetrievalQueryResponse resp1 = objectMapper.readValue(response1Json, RetrievalQueryResponse.class);
        assertThat(resp1.citations()).hasSize(1);
        assertThat(resp1.citations().get(0).chunkId()).isEqualTo(chunkA.getId());

        // 2. Repeat invocation -> MUST BE Cache Hit AND Citations MUST BE Preserved (not empty!)
        String response2Json = mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(true))
            .andExpect(jsonPath("$.citations", hasSize(1)))
            .andExpect(jsonPath("$.citations[0].chunkId").value(chunkA.getId().toString()))
            .andExpect(jsonPath("$.citations[0].documentName").value("citation_test_doc.txt"))
            .andReturn().getResponse().getContentAsString();

        RetrievalQueryResponse resp2 = objectMapper.readValue(response2Json, RetrievalQueryResponse.class);
        assertThat(resp2.citations()).hasSize(1);
        assertThat(resp2.citations().get(0).chunkId()).isEqualTo(chunkA.getId());
    }

    @Test
    @DisplayName("Verify useCache=false completely bypasses RCache retrieval and cache population")
    void testBypassCacheWhenDisabled() throws Exception {
        RetrievalQueryRequest noCacheRequest = new RetrievalQueryRequest(
            tenantA.getId(),
            "Citation verification target content without cache",
            null,
            "VECTOR",
            5,
            0.0,
            null,
            "mock",
            0.0,
            false // useCache = false
        );

        // First call
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(noCacheRequest)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(false))
            .andExpect(jsonPath("$.citations", hasSize(1)));

        // Second call with useCache=false must STILL be cacheHit=false
        mockMvc.perform(post("/api/v1/query")
                .header("X-API-Key", apiKeyA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(noCacheRequest)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.executionMetrics.cacheHit").value(false))
            .andExpect(jsonPath("$.citations", hasSize(1)));
    }
}

