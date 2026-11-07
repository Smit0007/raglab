package com.raglab;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.raglab.application.dto.GenerativeEvaluationRunRequest;
import com.raglab.application.service.evaluation.GenerativeEvaluationRunner;
import com.raglab.application.service.evaluation.GoldenDatasetService;
import com.raglab.application.service.llm.MockLlmClient;
import com.raglab.domain.entity.GoldenDatasetEntity;
import com.raglab.domain.entity.GoldenQaCaseEntity;
import com.raglab.domain.entity.TenantEntity;
import com.raglab.domain.repository.EvaluationResultRepository;
import com.raglab.domain.repository.ExperimentRunRepository;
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

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class GenerativeEvaluationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private GoldenDatasetService goldenDatasetService;

    @Autowired
    private ExperimentRunRepository experimentRunRepository;

    @Autowired
    private EvaluationResultRepository evaluationResultRepository;

    @Autowired
    private MockLlmClient mockLlmClient;

    private UUID tenantA;
    private UUID tenantB;
    private String apiKeyA;
    private String apiKeyB;

    @BeforeEach
    void setUp() {
        apiKeyA = "eval-key-a-" + UUID.randomUUID();
        apiKeyB = "eval-key-b-" + UUID.randomUUID();
        TenantEntity tA = tenantRepository.save(new TenantEntity("Tenant Eval A", ApiKeyAuthenticationFilter.hashKey(apiKeyA)));
        TenantEntity tB = tenantRepository.save(new TenantEntity("Tenant Eval B", ApiKeyAuthenticationFilter.hashKey(apiKeyB)));
        tenantA = tA.getId();
        tenantB = tB.getId();

        // Configure deterministic mock generator to return valid evaluation JSON when evaluator prompt is sent,
        // or grounded answers when RAG prompt is sent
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
            return "PostgreSQL pgvector supports approximate nearest neighbor search using HNSW indexes [1].";
        });
    }

    @AfterEach
    void tearDown() {
        mockLlmClient.reset();
    }

    @Test
    @DisplayName("End-to-end generative evaluation run with standard dataset seeding and metrics calculation")
    void testStandardEvaluationRun() throws Exception {
        GenerativeEvaluationRunRequest request = new GenerativeEvaluationRunRequest(
            "standard_eval_v1",
            1,
            "HYBRID_RRF",
            "mock-llama3",
            3,
            true, // allowMockEvaluator
            null
        );

        String responseJson = mockMvc.perform(post("/api/v1/evaluations/run-generative")
                .header("X-API-Key", apiKeyA)
                .header("X-Tenant-ID", tenantA.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.runId").isNotEmpty())
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.totalCases").value(3))
            .andExpect(jsonPath("$.completedCases").value(3))
            .andExpect(jsonPath("$.failedCases").value(0))
            .andExpect(jsonPath("$.averageContextRelevance").value(closeTo(0.90, 0.05)))
            .andExpect(jsonPath("$.averageAnswerRelevance").value(closeTo(0.85, 0.05)))
            .andExpect(jsonPath("$.averageFaithfulness").value(closeTo(0.95, 0.05)))
            .andExpect(jsonPath("$.caseResults", hasSize(3)))
            .andExpect(jsonPath("$.caseResults[0].metricsBreakdown.contextRelevanceRationale").isNotEmpty())
            .andReturn().getResponse().getContentAsString();

        Map<?, ?> map = objectMapper.readValue(responseJson, Map.class);
        UUID runId = UUID.fromString((String) map.get("runId"));

        // Verify dataset is marked immutable
        List<GoldenDatasetEntity> datasets = goldenDatasetService.listDatasets(tenantA);
        assertTrue(datasets.stream().anyMatch(d -> d.getId().equals("standard_eval_v1") && Boolean.TRUE.equals(d.getIsImmutable())));

        // Verify run retrieval API
        mockMvc.perform(get("/api/v1/evaluations/runs/" + runId)
                .header("X-API-Key", apiKeyA)
                .header("X-Tenant-ID", tenantA.toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.runId").value(runId.toString()))
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.resultsCount").value(3));

        // Verify run per-case results API
        mockMvc.perform(get("/api/v1/evaluations/runs/" + runId + "/results")
                .header("X-API-Key", apiKeyA)
                .header("X-Tenant-ID", tenantA.toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$", hasSize(3)))
            .andExpect(jsonPath("$[0].query").isNotEmpty())
            .andExpect(jsonPath("$[0].caseKey").isNotEmpty());
    }

    @Test
    @DisplayName("Tenant Isolation: Tenant B cannot access Tenant A's runs or dataset cases")
    void testTenantIsolation() throws Exception {
        // Run evaluation under Tenant A
        GenerativeEvaluationRunRequest request = new GenerativeEvaluationRunRequest(
            "isolated_eval",
            1,
            "HYBRID_RRF",
            "mock-llama3",
            3,
            true, // allowMockEvaluator
            null
        );

        String responseJson = mockMvc.perform(post("/api/v1/evaluations/run-generative")
                .header("X-API-Key", apiKeyA)
                .header("X-Tenant-ID", tenantA.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();

        Map<?, ?> map = objectMapper.readValue(responseJson, Map.class);
        UUID runIdA = UUID.fromString((String) map.get("runId"));

        // Tenant B attempts to fetch Tenant A's run -> 404
        mockMvc.perform(get("/api/v1/evaluations/runs/" + runIdA)
                .header("X-API-Key", apiKeyB)
                .header("X-Tenant-ID", tenantB.toString()))
            .andExpect(status().isNotFound());

        // Tenant B attempts to fetch Tenant A's run results -> 404
        mockMvc.perform(get("/api/v1/evaluations/runs/" + runIdA + "/results")
                .header("X-API-Key", apiKeyB)
                .header("X-Tenant-ID", tenantB.toString()))
            .andExpect(status().isNotFound());

        // Tenant B listing datasets should not see isolated_eval
        mockMvc.perform(get("/api/v1/evaluations/datasets")
                .header("X-API-Key", apiKeyB)
                .header("X-Tenant-ID", tenantB.toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[?(@.id == 'isolated_eval')]").isEmpty());
    }

    @Test
    @DisplayName("Evaluator fallback prevention: normal run without allowMock fails cleanly when Ollama is offline")
    void testOllamaUnavailableWithoutMockOptIn() throws Exception {
        GenerativeEvaluationRunRequest request = new GenerativeEvaluationRunRequest(
            "no_mock_run",
            1,
            "HYBRID_RRF",
            "llama3:8b",
            3,
            false, // mock explicitly disallowed
            null
        );

        mockMvc.perform(post("/api/v1/evaluations/run-generative")
                .header("X-API-Key", apiKeyA)
                .header("X-Tenant-ID", tenantA.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value(containsString("Ollama evaluator is unavailable")));
    }

    @Test
    @DisplayName("Immutability enforcement: cannot add cases to an evaluated immutable dataset")
    void testDatasetImmutability() {
        goldenDatasetService.createDataset(tenantA, "locked_dataset", 1, "Locked", "Immutable test");
        goldenDatasetService.addCase(tenantA, "locked_dataset", 1, "case1", "Q1?", "A1", List.of(), Map.of());
        goldenDatasetService.markImmutable(tenantA, "locked_dataset", 1);

        assertThrows(IllegalStateException.class, () ->
            goldenDatasetService.addCase(tenantA, "locked_dataset", 1, "case2", "Q2?", "A2", List.of(), Map.of())
        );
    }
}

