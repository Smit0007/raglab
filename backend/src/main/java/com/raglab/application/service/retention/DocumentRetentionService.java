package com.raglab.application.service.retention;

import com.raglab.domain.entity.DocumentEntity;
import com.raglab.domain.repository.ChunkEmbeddingsRepository;
import com.raglab.domain.repository.DocumentChunkRepository;
import com.raglab.domain.repository.DocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/**
 * Enterprise document lifecycle and automated retention service.
 * Regularly inspects documents past retention window and safely purges orphaned chunks and embeddings
 * within strict tenant isolation boundaries.
 */
@Service
public class DocumentRetentionService {

    private static final Logger log = LoggerFactory.getLogger(DocumentRetentionService.class);

    private final DocumentRepository documentRepository;
    private final DocumentChunkRepository chunkRepository;
    private final ChunkEmbeddingsRepository chunkEmbeddingsRepository;
    private final com.raglab.application.service.cache.TransactionalCacheInvalidationService cacheInvalidationService;

    public DocumentRetentionService(
        DocumentRepository documentRepository,
        DocumentChunkRepository chunkRepository,
        ChunkEmbeddingsRepository chunkEmbeddingsRepository,
        com.raglab.application.service.cache.TransactionalCacheInvalidationService cacheInvalidationService
    ) {
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.chunkEmbeddingsRepository = chunkEmbeddingsRepository;
        this.cacheInvalidationService = cacheInvalidationService;
    }

    /**
     * Executes tenant-isolated retention purge for documents older than retentionDays.
     */
    @Transactional
    public int purgeExpiredDocumentsForTenant(UUID tenantId, int retentionDays) {
        Instant cutoff = Instant.now().minus(retentionDays, ChronoUnit.DAYS);
        log.info("Executing retention purge for tenant {} older than cutoff: {}", tenantId, cutoff);

        List<DocumentEntity> expiredDocs = documentRepository.findExpiredDocuments(tenantId, cutoff);
        for (DocumentEntity doc : expiredDocs) {
            // Delete chunks for this document
            chunkRepository.deleteAllByTenantIdAndDocumentId(tenantId, doc.getId());
            documentRepository.delete(doc);
        }

        if (!expiredDocs.isEmpty() && cacheInvalidationService != null) {
            cacheInvalidationService.invalidateTenantAfterCommit(tenantId);
        }

        log.info("Purged {} expired documents for tenant {}", expiredDocs.size(), tenantId);
        return expiredDocs.size();
    }

    /**
     * System-wide retention purge across all tenants.
     */
    @Transactional
    public int purgeAllExpiredDocuments(int retentionDays) {
        Instant cutoff = Instant.now().minus(retentionDays, ChronoUnit.DAYS);
        log.info("Executing system-wide retention purge older than cutoff: {}", cutoff);

        List<DocumentEntity> expiredDocs = documentRepository.findAllExpiredDocuments(cutoff);
        for (DocumentEntity doc : expiredDocs) {
            chunkRepository.deleteAllByTenantIdAndDocumentId(doc.getTenantId(), doc.getId());
            documentRepository.delete(doc);
            if (cacheInvalidationService != null) {
                cacheInvalidationService.invalidateTenantAfterCommit(doc.getTenantId());
            }
        }

        return expiredDocs.size();
    }
}
