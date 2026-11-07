package com.raglab.application.service.evaluation;

import com.raglab.domain.entity.DocumentChunkEntity;
import com.raglab.domain.entity.DocumentEntity;
import com.raglab.domain.repository.DocumentChunkRepository;
import com.raglab.domain.repository.DocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Validates ground-truth relevance judgments against actual PostgreSQL corpus documents and chunks.
 * Ensures:
 * 1. Document exists and belongs to the specified tenant.
 * 2. Chunks exist, have valid non-null vector embeddings, and match expected gold doc tokens.
 * 3. Maps parent document relevance to chunk-level relevance sets.
 */
@Service
@Transactional(readOnly = true)
public class GroundTruthRelevanceService {

    private static final Logger log = LoggerFactory.getLogger(GroundTruthRelevanceService.class);

    private final DocumentRepository documentRepository;
    private final DocumentChunkRepository documentChunkRepository;

    public GroundTruthRelevanceService(
        DocumentRepository documentRepository,
        DocumentChunkRepository documentChunkRepository
    ) {
        this.documentRepository = documentRepository;
        this.documentChunkRepository = documentChunkRepository;
    }

    public record GroundTruthValidationResult(
        boolean isValid,
        UUID tenantId,
        String goldDocId,
        UUID documentId,
        String documentFilename,
        Set<UUID> verifiedChunkIds,
        int totalIndexedChunks,
        List<String> validationErrors
    ) {}

    /**
     * Validates that a logical benchmark goldDocId has actual indexed chunks in the database for the given tenant.
     */
    public GroundTruthValidationResult validateGoldDocRelevance(UUID tenantId, String goldDocId) {
        if (tenantId == null) {
            return new GroundTruthValidationResult(false, null, goldDocId, null, null, Set.of(), 0, List.of("tenantId cannot be null"));
        }
        if (goldDocId == null || goldDocId.isBlank()) {
            return new GroundTruthValidationResult(false, tenantId, goldDocId, null, null, Set.of(), 0, List.of("goldDocId cannot be blank"));
        }

        List<DocumentEntity> tenantDocs = documentRepository.findAllByTenantId(tenantId);
        List<String> errors = new ArrayList<>();

        // Locate document containing metadata or filename matching goldDocId
        Optional<DocumentEntity> matchedDoc = tenantDocs.stream()
            .filter(d -> matchesGoldDoc(d, goldDocId))
            .findFirst();

        // Also search chunks directly if document doesn't explicitly name goldDocId
        Set<UUID> verifiedChunkIds = new HashSet<>();
        UUID resolvedDocId = null;
        String resolvedFilename = null;

        if (matchedDoc.isPresent()) {
            DocumentEntity doc = matchedDoc.get();
            resolvedDocId = doc.getId();
            resolvedFilename = doc.getFilename();
            List<DocumentChunkEntity> chunks = documentChunkRepository.findAllByTenantIdAndDocumentIdOrderByChunkIndexAsc(tenantId, doc.getId());
            for (DocumentChunkEntity chunk : chunks) {
                if (chunk.getEmbedding() != null) {
                    if (chunkMatchesGoldDoc(chunk, goldDocId)) {
                        verifiedChunkIds.add(chunk.getId());
                    }
                } else {
                    errors.add("Chunk " + chunk.getId() + " has NULL embedding in doc " + doc.getId());
                }
            }
        }

        // If no chunks found via doc match, sweep tenant chunks for metadata gold_doc_id
        if (verifiedChunkIds.isEmpty()) {
            for (DocumentEntity d : tenantDocs) {
                List<DocumentChunkEntity> chunks = documentChunkRepository.findAllByTenantIdAndDocumentIdOrderByChunkIndexAsc(tenantId, d.getId());
                for (DocumentChunkEntity chunk : chunks) {
                    if (chunkMatchesGoldDoc(chunk, goldDocId)) {
                        if (chunk.getEmbedding() != null) {
                            verifiedChunkIds.add(chunk.getId());
                            resolvedDocId = d.getId();
                            resolvedFilename = d.getFilename();
                        } else {
                            errors.add("Chunk " + chunk.getId() + " has NULL embedding");
                        }
                    }
                }
            }
        }

        if (verifiedChunkIds.isEmpty()) {
            errors.add("No valid indexed chunks with non-null embeddings found for gold_doc_id: " + goldDocId);
        }

        boolean valid = errors.isEmpty() && !verifiedChunkIds.isEmpty();
        return new GroundTruthValidationResult(
            valid,
            tenantId,
            goldDocId,
            resolvedDocId,
            resolvedFilename,
            Collections.unmodifiableSet(verifiedChunkIds),
            verifiedChunkIds.size(),
            errors
        );
    }

    private boolean matchesGoldDoc(DocumentEntity doc, String goldDocId) {
        if (doc.getFilename() != null && doc.getFilename().toLowerCase().contains(goldDocId.toLowerCase())) {
            return true;
        }
        if (doc.getMetadata() != null && goldDocId.equals(doc.getMetadata().get("gold_doc_id"))) {
            return true;
        }
        return false;
    }

    private boolean chunkMatchesGoldDoc(DocumentChunkEntity chunk, String goldDocId) {
        if (chunk.getMetadata() != null && goldDocId.equals(chunk.getMetadata().get("gold_doc_id"))) {
            return true;
        }
        if (chunk.getContent() != null && chunk.getContent().contains(goldDocId)) {
            return true;
        }
        return false;
    }
}

