package com.raglab.application.service;

import com.pgvector.PGvector;
import com.raglab.application.dto.ChunkResponse;
import com.raglab.application.dto.CreateChunkRequest;
import com.raglab.application.service.cache.TransactionalCacheInvalidationService;
import com.raglab.domain.entity.DocumentChunkEntity;
import com.raglab.domain.repository.DocumentChunkRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional
public class DocumentChunkService {

    private final DocumentChunkRepository chunkRepository;
    private final TransactionalCacheInvalidationService cacheInvalidationService;

    public DocumentChunkService(
        DocumentChunkRepository chunkRepository,
        TransactionalCacheInvalidationService cacheInvalidationService
    ) {
        this.chunkRepository = chunkRepository;
        this.cacheInvalidationService = cacheInvalidationService;
    }

    public ChunkResponse createChunk(CreateChunkRequest request) {
        if (request.documentId() == null) {
            throw new IllegalArgumentException("documentId is required");
        }
        if (request.tenantId() == null) {
            throw new IllegalArgumentException("tenantId is required");
        }
        if (request.content() == null || request.content().isBlank()) {
            throw new IllegalArgumentException("content is required");
        }

        String embeddingString = null;
        if (request.embedding() != null) {
            embeddingString = new PGvector(request.embedding()).getValue();
        }

        DocumentChunkEntity entity = new DocumentChunkEntity(
            request.documentId(),
            request.tenantId(),
            request.chunkIndex() != null ? request.chunkIndex() : 0,
            request.content(),
            request.tokenCount() != null ? request.tokenCount() : 0,
            embeddingString,
            request.metadata()
        );

        DocumentChunkEntity saved = chunkRepository.save(entity);
        if (cacheInvalidationService != null) {
            cacheInvalidationService.invalidateTenantAfterCommit(request.tenantId());
        }
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public Optional<ChunkResponse> getChunk(UUID chunkId) {
        return chunkRepository.findById(chunkId).map(this::toResponse);
    }

    @Transactional(readOnly = true)
    public Optional<ChunkResponse> getChunk(UUID chunkId, UUID tenantId) {
        return chunkRepository.findByIdAndTenantId(chunkId, tenantId).map(this::toResponse);
    }

    @Transactional(readOnly = true)
    public List<ChunkResponse> getChunksByDocumentId(UUID documentId) {
        return chunkRepository.findAllByDocumentIdOrderByChunkIndexAsc(documentId).stream()
            .map(this::toResponse)
            .toList();
    }

    @Transactional(readOnly = true)
    public List<ChunkResponse> getChunksByDocumentId(UUID documentId, UUID tenantId) {
        return chunkRepository.findAllByTenantIdAndDocumentIdOrderByChunkIndexAsc(tenantId, documentId).stream()
            .map(this::toResponse)
            .toList();
    }

    public ChunkResponse updateEmbedding(UUID chunkId, float[] embedding) {
        DocumentChunkEntity entity = chunkRepository.findById(chunkId)
            .orElseThrow(() -> new IllegalArgumentException("Chunk not found with ID: " + chunkId));

        if (embedding != null) {
            entity.setEmbedding(new PGvector(embedding).getValue());
        } else {
            entity.setEmbedding(null);
        }

        DocumentChunkEntity saved = chunkRepository.save(entity);
        if (cacheInvalidationService != null && saved.getTenantId() != null) {
            cacheInvalidationService.invalidateTenantAfterCommit(saved.getTenantId());
        }
        return toResponse(saved);
    }

    public ChunkResponse updateEmbedding(UUID chunkId, UUID tenantId, float[] embedding) {
        DocumentChunkEntity entity = chunkRepository.findByIdAndTenantId(chunkId, tenantId)
            .orElseThrow(() -> new IllegalArgumentException("Chunk not found with ID: " + chunkId));

        if (embedding != null) {
            entity.setEmbedding(new PGvector(embedding).getValue());
        } else {
            entity.setEmbedding(null);
        }

        DocumentChunkEntity saved = chunkRepository.save(entity);
        if (cacheInvalidationService != null) {
            cacheInvalidationService.invalidateTenantAfterCommit(tenantId);
        }
        return toResponse(saved);
    }

    public void deleteChunksByDocumentId(UUID documentId) {
        List<DocumentChunkEntity> existing = chunkRepository.findAllByDocumentIdOrderByChunkIndexAsc(documentId);
        chunkRepository.deleteAllByDocumentId(documentId);
        if (cacheInvalidationService != null && !existing.isEmpty()) {
            UUID tenantId = existing.get(0).getTenantId();
            if (tenantId != null) {
                cacheInvalidationService.invalidateTenantAfterCommit(tenantId);
            }
        }
    }

    private ChunkResponse toResponse(DocumentChunkEntity entity) {
        float[] embeddingArr = null;
        if (entity.getEmbedding() != null && !entity.getEmbedding().isBlank()) {
            try {
                embeddingArr = new PGvector(entity.getEmbedding()).toArray();
            } catch (Exception ignored) {
            }
        }

        return new ChunkResponse(
            entity.getId(),
            entity.getDocumentId(),
            entity.getTenantId(),
            entity.getChunkIndex(),
            entity.getContent(),
            entity.getTokenCount(),
            embeddingArr,
            entity.getMetadata(),
            entity.getCreatedAt()
        );
    }
}
