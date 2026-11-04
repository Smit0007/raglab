package com.raglab.application.service.retrieval;

import com.raglab.application.dto.VectorSearchResult;
import com.raglab.domain.entity.DocumentChunkEntity;
import com.raglab.domain.repository.DocumentChunkRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class LexicalSearchService {

    private final DocumentChunkRepository chunkRepository;

    public LexicalSearchService(DocumentChunkRepository chunkRepository) {
        this.chunkRepository = chunkRepository;
    }

    public List<VectorSearchResult> search(
        UUID tenantId,
        String query,
        int topK,
        List<UUID> documentIds
    ) {
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId is required");
        }
        if (query == null || query.trim().isEmpty()) {
            return List.of();
        }

        int limit = topK > 0 ? topK : 5;
        List<DocumentChunkEntity> entities;

        if (documentIds != null && !documentIds.isEmpty()) {
            entities = chunkRepository.findLexicalChunksInDocuments(tenantId, documentIds, query.trim(), limit);
        } else {
            entities = chunkRepository.findLexicalChunks(tenantId, query.trim(), limit);
        }

        return entities.stream().map(entity -> new VectorSearchResult(
            entity.getId(),
            entity.getDocumentId(),
            entity.getTenantId(),
            entity.getChunkIndex(),
            entity.getContent(),
            entity.getTokenCount(),
            entity.getMetadata(),
            null // Lexical rank score will be managed via RRF rank positions
        )).toList();
    }
}

