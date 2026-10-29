package com.raglab;

import com.raglab.application.service.retention.DocumentRetentionService;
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

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
public class Phase30DocumentRetentionIntegrationTest {

    @Autowired
    private DocumentRetentionService retentionService;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentChunkRepository chunkRepository;

    @Autowired
    private TenantRepository tenantRepository;

    private UUID tenantA;
    private UUID tenantB;
    private DocumentEntity docA;
    private DocumentEntity docB;

    @BeforeEach
    void setUp() {
        TenantEntity tA = tenantRepository.save(new TenantEntity("Tenant Retention A", UUID.randomUUID().toString()));
        TenantEntity tB = tenantRepository.save(new TenantEntity("Tenant Retention B", UUID.randomUUID().toString()));
        tenantA = tA.getId();
        tenantB = tB.getId();

        docA = new DocumentEntity(tenantA, "old_doc_a.txt", "text/plain", 100L, "hash_a", "/storage/old_a", new HashMap<>());
        docA.setCreatedAt(Instant.now().minus(40, ChronoUnit.DAYS));
        docA = documentRepository.save(docA);

        chunkRepository.save(new DocumentChunkEntity(
            docA.getId(), tenantA, 0, "Chunk content of doc A", 5, null, new HashMap<>()
        ));

        docB = new DocumentEntity(tenantB, "fresh_doc_b.txt", "text/plain", 200L, "hash_b", "/storage/fresh_b", new HashMap<>());
        docB.setCreatedAt(Instant.now().minus(2, ChronoUnit.DAYS));
        docB = documentRepository.save(docB);

        chunkRepository.save(new DocumentChunkEntity(
            docB.getId(), tenantB, 0, "Chunk content of doc B", 5, null, new HashMap<>()
        ));
    }

    @Test
    @DisplayName("Verify tenant-scoped retention purge removes expired documents and chunks without touching another tenant")
    void testTenantScopedRetentionPurge() {
        // Purge documents older than 30 days for Tenant A
        int purged = retentionService.purgeExpiredDocumentsForTenant(tenantA, 30);
        assertThat(purged).isEqualTo(1);

        // Verify doc A is removed
        assertThat(documentRepository.findById(docA.getId())).isEmpty();
        assertThat(chunkRepository.findAllByTenantIdAndDocumentId(tenantA, docA.getId())).isEmpty();

        // Verify doc B of Tenant B is completely intact
        assertThat(documentRepository.findById(docB.getId())).isPresent();
        assertThat(chunkRepository.findAllByTenantIdAndDocumentId(tenantB, docB.getId())).hasSize(1);
    }
}

