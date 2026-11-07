package com.raglab;

import com.raglab.application.service.RagRetrievalService;
import com.raglab.application.service.evaluation.ResearchReproductionService;
import com.raglab.application.service.llm.MockLlmClient;
import com.raglab.domain.entity.DocumentChunkEntity;
import com.raglab.domain.entity.DocumentEntity;
import com.raglab.domain.entity.TenantEntity;
import com.raglab.domain.repository.DocumentChunkRepository;
import com.raglab.domain.repository.DocumentRepository;
import com.raglab.domain.repository.TenantRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
public class Phase23ResearchReproductionIntegrationTest {

    @Autowired
    private ResearchReproductionService researchService;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentChunkRepository documentChunkRepository;

    @Autowired
    private MockLlmClient mockLlmClient;

    private UUID tenantId;
    private DocumentEntity sampleDoc;
    private DocumentChunkEntity chunkTarget;

    @BeforeEach
    void setUp() {
        TenantEntity tenant = tenantRepository.save(new TenantEntity("Phase 23 Eval Tenant", UUID.randomUUID().toString()));
        tenantId = tenant.getId();

        sampleDoc = documentRepository.save(new DocumentEntity(
            tenantId,
            "research_consensus_corpus.txt",
            "text/plain",
            2048L,
            "hash_p23_" + UUID.randomUUID(),
            "/storage/corpus.txt",
            Map.of("field", "distributed-systems")
        ));

        // Create target document chunk with realistic pseudo embedding
        float[] targetEmb = RagRetrievalService.generatePseudoEmbedding("Raft protocol solves distributed consensus with replicated state logs and heartbeats.", 768);
        chunkTarget = documentChunkRepository.save(new DocumentChunkEntity(
            sampleDoc.getId(),
            tenantId,
            0,
            "Raft protocol solves distributed consensus with replicated state logs and heartbeats.",
            14,
            new com.pgvector.PGvector(targetEmb).getValue(),
            Map.of("section", "core")
        ));

        // Create distractor chunks
        for (int i = 1; i <= 5; i++) {
            float[] distractorEmb = RagRetrievalService.generatePseudoEmbedding("Distractor topic " + i + " unrelated content about weather or cooking.", 768);
            documentChunkRepository.save(new DocumentChunkEntity(
                sampleDoc.getId(),
                tenantId,
                i,
                "Distractor topic " + i + " unrelated content about weather or cooking.",
                10,
                new com.pgvector.PGvector(distractorEmb).getValue(),
                Map.of("section", "distractor")
            ));
        }

        mockLlmClient.setResponseGenerator(req -> {
            if (req.userPrompt().contains("hypothetical document")) {
                return "The Raft consensus algorithm manages distributed cluster state logs and leader election.";
            } else if (req.userPrompt().contains("diverse alternative queries")) {
                return "1. What is Raft consensus?\n2. How does state replication work in clusters?";
            } else if (req.userPrompt().contains("Matryoshka")) {
                return "The Matryoshka dimension truncation achieves target 256 dimensions.";
            }
            return "Raft protocol maintains replicated logs in distributed systems.";
        });
    }

    @AfterEach
    void tearDown() {
        mockLlmClient.reset();
    }

    @Test
    @DisplayName("Phase 23: Run empirical HyDE reproduction benchmark against live PostgreSQL vector store")
    void testHydeReproductionExperiment() {
        String testQuery = "How does Raft solve consensus in distributed systems?";
        Set<UUID> targets = Set.of(chunkTarget.getId());

        ResearchReproductionService.BenchmarkExperimentResult result = researchService.runHydeReproductionExperiment(
            tenantId,
            testQuery,
            targets,
            5
        );

        assertThat(result).isNotNull();
        assertThat(result.experimentName()).contains("HyDE");
        assertThat(result.aggregateBaselineMetrics()).containsKey("recall@5");
        assertThat(result.aggregateExperimentalMetrics()).containsKey("recall@5");
        assertThat(result.latencyPercentiles().p50Ms()).isGreaterThan(0.0);
    }

    @Test
    @DisplayName("Phase 23: Run empirical RRF reproduction benchmark against live retrieval pipeline")
    void testRrfReproductionExperiment() {
        String testQuery = "What is Raft consensus?";
        Set<UUID> targets = Set.of(chunkTarget.getId());

        ResearchReproductionService.BenchmarkExperimentResult result = researchService.runRrfReproductionExperiment(
            tenantId,
            testQuery,
            targets,
            5
        );

        assertThat(result).isNotNull();
        assertThat(result.experimentName()).contains("Reciprocal Rank Fusion");
        assertThat(result.aggregateBaselineMetrics()).containsKey("mrr");
        assertThat(result.aggregateExperimentalMetrics()).containsKey("mrr");
    }

    @Test
    @DisplayName("Phase 23: Run empirical Lost in the Middle context position sensitivity curve across 5 positions")
    void testLostInTheMiddleCurve() {
        String targetFact = "The proprietary Matryoshka dimension target configuration is exactly 256 dimensions.";
        String question = "What is the exact target dimension of the Matryoshka representation?";

        ResearchReproductionService.LostInTheMiddleReport report = researchService.runLostInTheMiddleExperiment(
            targetFact,
            question,
            null // triggers default long distractor passages
        );

        assertThat(report).isNotNull();
        assertThat(report.positionMeasurements()).hasSize(5);
        assertThat(report.positionMeasurements().get(0).relativePosition()).isEqualTo(0.0);
        assertThat(report.positionMeasurements().get(1).relativePosition()).isEqualTo(0.25);
        assertThat(report.positionMeasurements().get(2).relativePosition()).isEqualTo(0.50);
        assertThat(report.positionMeasurements().get(3).relativePosition()).isEqualTo(0.75);
        assertThat(report.positionMeasurements().get(4).relativePosition()).isEqualTo(1.0);
        assertThat(report.positionMeasurements().get(0).factAccuratelyExtracted()).isTrue();
    }

    @Test
    @DisplayName("Phase 23: Run full multi-query benchmark suite loading golden dataset")
    void testFullBenchmarkSuiteWithGoldenDataset() {
        com.raglab.application.dto.ResearchReproductionRunRequest req = new com.raglab.application.dto.ResearchReproductionRunRequest(
            "evaluation/datasets/golden_benchmark_dataset.jsonl",
            List.of("HYDE", "RRF", "LOST_IN_THE_MIDDLE"),
            5,
            60
        );

        List<Object> results = researchService.runFullBenchmarkSuite(tenantId, req);
        assertThat(results).hasSize(3);

        ResearchReproductionService.BenchmarkExperimentResult hydeRes = (ResearchReproductionService.BenchmarkExperimentResult) results.get(0);
        assertThat(hydeRes.perQueryResults()).hasSize(5);
        assertThat(hydeRes.aggregateExperimentalMetrics()).containsKey("recall@5");

        ResearchReproductionService.BenchmarkExperimentResult rrfRes = (ResearchReproductionService.BenchmarkExperimentResult) results.get(1);
        assertThat(rrfRes.perQueryResults()).hasSize(5);
        assertThat(rrfRes.configuration()).containsEntry("fusion_k", 60);

        ResearchReproductionService.LostInTheMiddleReport litmRes = (ResearchReproductionService.LostInTheMiddleReport) results.get(2);
        assertThat(litmRes.positionMeasurements()).hasSize(5);
        assertThat(litmRes.provenance()).isNotNull();
        assertThat(litmRes.executionClassification()).isEqualTo("MOCK_VALIDATION");
    }

    @Test
    @DisplayName("Phase 23: Strict LLM mode validation throws when REAL is requested but provider is absent")
    void testStrictRealModeThrowsWhenProviderUnavailable() {
        com.raglab.application.dto.ResearchReproductionRunRequest realReq = new com.raglab.application.dto.ResearchReproductionRunRequest(
            "evaluation/datasets/golden_benchmark_dataset.jsonl",
            List.of("LOST_IN_THE_MIDDLE"),
            5,
            60,
            "REAL",
            5
        );

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            researchService.runFullBenchmarkSuite(tenantId, realReq)
        ).isInstanceOf(com.raglab.application.service.llm.LlmProviderUnavailableException.class)
         .hasMessageContaining("Real LLM inference required");
    }
}

