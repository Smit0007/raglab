package com.raglab;

import com.raglab.application.dto.RetrievalQueryRequest;
import com.raglab.application.dto.RetrievalQueryResponse;
import com.raglab.application.service.RagRetrievalService;
import com.raglab.application.service.llm.MockLlmClient;
import com.raglab.application.service.retrieval.QueryTransformationService;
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

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class Phase18QueryTransformationIntegrationTest {

    @Autowired
    private QueryTransformationService queryTransformationService;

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

    private TenantEntity tenant;
    private DocumentEntity doc;
    private DocumentChunkEntity chunk1;
    private DocumentChunkEntity chunk2;

    @BeforeEach
    void setUp() {
        tenant = tenantRepository.save(new TenantEntity("Phase 18 Tenant", UUID.randomUUID().toString()));

        doc = documentRepository.save(new DocumentEntity(
            tenant.getId(),
            "distributed_consensus.txt",
            "text/plain",
            1200L,
            "hash_" + UUID.randomUUID(),
            "/storage/distributed_consensus.txt",
            Map.of("topic", "consensus")
        ));

        float[] emb1 = RagRetrievalService.generatePseudoEmbedding("Raft and Paxos are consensus algorithms designed for fault-tolerant state machines.", 768);
        chunk1 = documentChunkRepository.save(new DocumentChunkEntity(
            doc.getId(),
            tenant.getId(),
            0,
            "Raft and Paxos are consensus algorithms designed for fault-tolerant state machines.",
            15,
            new com.pgvector.PGvector(emb1).getValue(),
            Map.of("section", "algorithms")
        ));

        float[] emb2 = RagRetrievalService.generatePseudoEmbedding("Leader election and log replication ensure cluster state consistency.", 768);
        chunk2 = documentChunkRepository.save(new DocumentChunkEntity(
            doc.getId(),
            tenant.getId(),
            1,
            "Leader election and log replication ensure cluster state consistency.",
            12,
            new com.pgvector.PGvector(emb2).getValue(),
            Map.of("section", "replication")
        ));

        mockLlmClient.setResponseGenerator(req -> {
            if (req.userPrompt().contains("hypothetical document")) {
                return "Consensus algorithms like Raft manage replicated logs across a distributed cluster.";
            } else if (req.userPrompt().contains("diverse alternative queries")) {
                return "1. What is Raft consensus?\n2. How does leader election work in distributed systems?\n3. State machine replication";
            } else if (req.userPrompt().contains("step-back prompting")) {
                return "What are the principles of distributed systems fault tolerance?";
            }
            return "Consensus in distributed systems ensures nodes agree on shared state [1].";
        });
    }

    @AfterEach
    void tearDown() {
        mockLlmClient.reset();
    }

    @Test
    @DisplayName("Phase 18: HyDE generates hypothetical passage and successfully retrieves grounded context")
    void testHydeRetrievalStrategy() {
        String hypoDoc = queryTransformationService.generateHypotheticalDocument("How does consensus work?", "mock");
        assertNotNull(hypoDoc);
        assertTrue(hypoDoc.contains("Raft"), "Hypothetical document should contain generated conceptual keywords");

        RetrievalQueryRequest request = new RetrievalQueryRequest(
            tenant.getId(),
            "How does consensus work?",
            null,
            "HYDE",
            5,
            0.0,
            null,
            "mock",
            0.0,
            false
        );

        RetrievalQueryResponse response = ragRetrievalService.executeQuery(request);
        assertNotNull(response);
        assertNotNull(response.answer());
        assertFalse(response.answer().isBlank());
        assertNotNull(response.executionMetrics().get("candidateCount"));
        assertTrue((Integer) response.executionMetrics().get("candidateCount") > 0, "HyDE retrieval should return matching candidates");
    }

    @Test
    @DisplayName("Phase 18: Multi-Query expansion extracts diverse variations and fuses candidates via RRF")
    void testMultiQueryRetrievalStrategy() {
        List<String> variations = queryTransformationService.expandMultiQuery("How does consensus work?", "mock", 3);
        assertNotNull(variations);
        assertTrue(variations.size() >= 2, "Multi-query should produce at least 2 distinct variations");

        RetrievalQueryRequest request = new RetrievalQueryRequest(
            tenant.getId(),
            "How does consensus work?",
            null,
            "MULTI_QUERY",
            5,
            0.0,
            null,
            "mock",
            0.0,
            false
        );

        RetrievalQueryResponse response = ragRetrievalService.executeQuery(request);
        assertNotNull(response);
        assertNotNull(response.answer());
        assertTrue((Integer) response.executionMetrics().get("candidateCount") > 0, "Multi-query RRF should return candidate chunks");
    }

    @Test
    @DisplayName("Phase 18: Step-back prompting abstracts query and combines specific and conceptual context")
    void testStepBackRetrievalStrategy() {
        String stepBack = queryTransformationService.generateStepBackQuery("Why does Raft election time out?", "mock");
        assertNotNull(stepBack);

        RetrievalQueryRequest request = new RetrievalQueryRequest(
            tenant.getId(),
            "Why does Raft election time out?",
            null,
            "STEP_BACK",
            5,
            0.0,
            null,
            "mock",
            0.0,
            false
        );

        RetrievalQueryResponse response = ragRetrievalService.executeQuery(request);
        assertNotNull(response);
        assertNotNull(response.answer());
    }
}

