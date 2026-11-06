package com.raglab.application.service.evaluation;

import com.raglab.RaglabApplication;
import com.raglab.application.service.RagRetrievalService;
import com.raglab.domain.entity.DocumentChunkEntity;
import com.raglab.domain.entity.DocumentEntity;
import com.raglab.domain.entity.TenantEntity;
import com.raglab.domain.repository.DocumentChunkRepository;
import com.raglab.domain.repository.DocumentRepository;
import com.raglab.domain.repository.TenantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = RaglabApplication.class)
@ActiveProfiles("test")
@Transactional
public class GroundTruthRelevanceServiceTest {

    @Autowired
    private GroundTruthRelevanceService groundTruthRelevanceService;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentChunkRepository documentChunkRepository;

    private UUID tenantId;

    @BeforeEach
    void setUp() {
        TenantEntity tenant = tenantRepository.save(new TenantEntity("Ground Truth Test Tenant", UUID.randomUUID().toString()));
        tenantId = tenant.getId();
    }

    @Test
    @DisplayName("Successfully validate ground truth judgment when chunk and document exist with vector")
    void testValidateGroundTruthSuccess() {
        DocumentEntity doc = documentRepository.save(new DocumentEntity(
            tenantId,
            "ground_truth_doc.txt",
            "text/plain",
            1024L,
            "hash_" + UUID.randomUUID(),
            "/docs/ground_truth.txt",
            Map.of("gold_doc_id", "doc_test_1")
        ));

        float[] emb = RagRetrievalService.generatePseudoEmbedding("Valid ground truth chunk content.", 768);
        DocumentChunkEntity chunk = documentChunkRepository.save(new DocumentChunkEntity(
            doc.getId(),
            tenantId,
            0,
            "Valid ground truth chunk content.",
            6,
            new com.pgvector.PGvector(emb).getValue(),
            Map.of("gold_doc_id", "doc_test_1")
        ));

        GroundTruthRelevanceService.GroundTruthValidationResult result = 
            groundTruthRelevanceService.validateGoldDocRelevance(tenantId, "doc_test_1");

        assertThat(result.isValid()).isTrue();
        assertThat(result.verifiedChunkIds()).contains(chunk.getId());
        assertThat(result.validationErrors()).isEmpty();
    }

    @Test
    @DisplayName("Fail validation when document belongs to another tenant")
    void testTenantMismatchRejected() {
        TenantEntity otherTenant = tenantRepository.save(new TenantEntity("Other Tenant", UUID.randomUUID().toString()));
        DocumentEntity doc = documentRepository.save(new DocumentEntity(
            otherTenant.getId(),
            "other_doc.txt",
            "text/plain",
            1024L,
            "hash_" + UUID.randomUUID(),
            "/docs/other.txt",
            Map.of("gold_doc_id", "doc_cross_tenant")
        ));

        float[] emb = RagRetrievalService.generatePseudoEmbedding("Cross-tenant chunk.", 768);
        documentChunkRepository.save(new DocumentChunkEntity(
            doc.getId(),
            otherTenant.getId(),
            0,
            "Cross-tenant chunk.",
            5,
            new com.pgvector.PGvector(emb).getValue(),
            Map.of("gold_doc_id", "doc_cross_tenant")
        ));

        GroundTruthRelevanceService.GroundTruthValidationResult result = 
            groundTruthRelevanceService.validateGoldDocRelevance(tenantId, "doc_cross_tenant");

        assertThat(result.isValid()).isFalse();
        assertThat(result.verifiedChunkIds()).isEmpty();
        assertThat(result.validationErrors()).anyMatch(err -> err.contains("No valid indexed chunks"));
    }

    @Test
    @DisplayName("Fail validation when chunk embedding is null")
    void testNullEmbeddingRejected() {
        DocumentEntity doc = documentRepository.save(new DocumentEntity(
            tenantId,
            "null_emb_doc.txt",
            "text/plain",
            1024L,
            "hash_" + UUID.randomUUID(),
            "/docs/null_emb.txt",
            Map.of("gold_doc_id", "doc_null_emb")
        ));

        documentChunkRepository.save(new DocumentChunkEntity(
            doc.getId(),
            tenantId,
            0,
            "Chunk without embedding vector.",
            5,
            null,
            Map.of("gold_doc_id", "doc_null_emb")
        ));

        GroundTruthRelevanceService.GroundTruthValidationResult result = 
            groundTruthRelevanceService.validateGoldDocRelevance(tenantId, "doc_null_emb");

        assertThat(result.isValid()).isFalse();
        assertThat(result.validationErrors()).anyMatch(err -> err.contains("NULL embedding"));
    }
}
