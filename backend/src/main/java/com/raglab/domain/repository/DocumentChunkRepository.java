package com.raglab.domain.repository;

import com.raglab.domain.entity.DocumentChunkEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface DocumentChunkRepository extends JpaRepository<DocumentChunkEntity, UUID> {

    List<DocumentChunkEntity> findAllByDocumentIdOrderByChunkIndexAsc(UUID documentId);

    List<DocumentChunkEntity> findAllByTenantIdAndDocumentId(UUID tenantId, UUID documentId);

    List<DocumentChunkEntity> findAllByTenantIdAndDocumentIdOrderByChunkIndexAsc(UUID tenantId, UUID documentId);

    List<DocumentChunkEntity> findAllByParentChunkId(UUID parentChunkId);

    java.util.Optional<DocumentChunkEntity> findByIdAndTenantId(UUID id, UUID tenantId);

    void deleteAllByTenantIdAndDocumentId(UUID tenantId, UUID documentId);

    void deleteByIdAndTenantId(UUID id, UUID tenantId);

    void deleteAllByDocumentId(UUID documentId);

    /**
     * Cosine similarity search using pgvector `<=>` operator (cosine distance).
     * Cosine similarity = 1 - cosine_distance.
     */
    @Query(value = """
        SELECT c.*, (1 - (c.embedding <=> cast(:queryVector as vector))) AS similarity_score
        FROM document_chunks c
        WHERE c.tenant_id = :tenantId
          AND c.embedding IS NOT NULL
          AND (1 - (c.embedding <=> cast(:queryVector as vector))) >= :minScore
        ORDER BY c.embedding <=> cast(:queryVector as vector) ASC
        LIMIT :topK
        """, nativeQuery = true)
    List<DocumentChunkEntity> findSimilarChunks(
        @Param("tenantId") UUID tenantId,
        @Param("queryVector") String queryVector,
        @Param("topK") int topK,
        @Param("minScore") double minScore
    );

    /**
     * Cosine similarity search filtered by specific document IDs.
     */
    @Query(value = """
        SELECT c.*
        FROM document_chunks c
        WHERE c.tenant_id = :tenantId
          AND c.document_id IN (:documentIds)
          AND c.embedding IS NOT NULL
          AND (1 - (c.embedding <=> cast(:queryVector as vector))) >= :minScore
        ORDER BY c.embedding <=> cast(:queryVector as vector) ASC
        LIMIT :topK
        """, nativeQuery = true)
    List<DocumentChunkEntity> findSimilarChunksInDocuments(
        @Param("tenantId") UUID tenantId,
        @Param("documentIds") List<UUID> documentIds,
        @Param("queryVector") String queryVector,
        @Param("topK") int topK,
        @Param("minScore") double minScore
    );

    /**
     * Exact exhaustive k-NN search (ignoring HNSW index) for recall benchmarking.
     */
    @Query(value = """
        SET LOCAL enable_indexscan = off;
        SELECT c.*
        FROM document_chunks c
        WHERE c.tenant_id = :tenantId
          AND c.embedding IS NOT NULL
        ORDER BY c.embedding <=> cast(:queryVector as vector) ASC
        LIMIT :topK;
        """, nativeQuery = true)
    List<DocumentChunkEntity> findExactNearestChunks(
        @Param("tenantId") UUID tenantId,
        @Param("queryVector") String queryVector,
        @Param("topK") int topK
    );

    /**
     * Lexical full-text search using PostgreSQL tsvector and plainto_tsquery.
     * Orders results by ts_rank_cd descending, with chunk_id ascending for deterministic tie-breaking.
     */
    @Query(value = """
        SELECT c.*
        FROM document_chunks c
        WHERE c.tenant_id = :tenantId
          AND c.tsv_content @@ plainto_tsquery('english', :query)
        ORDER BY ts_rank_cd(c.tsv_content, plainto_tsquery('english', :query)) DESC, c.id ASC
        LIMIT :topK
        """, nativeQuery = true)
    List<DocumentChunkEntity> findLexicalChunks(
        @Param("tenantId") UUID tenantId,
        @Param("query") String query,
        @Param("topK") int topK
    );

    /**
     * Lexical full-text search filtered by specific document IDs.
     */
    @Query(value = """
        SELECT c.*
        FROM document_chunks c
        WHERE c.tenant_id = :tenantId
          AND c.document_id IN (:documentIds)
          AND c.tsv_content @@ plainto_tsquery('english', :query)
        ORDER BY ts_rank_cd(c.tsv_content, plainto_tsquery('english', :query)) DESC, c.id ASC
        LIMIT :topK
        """, nativeQuery = true)
    List<DocumentChunkEntity> findLexicalChunksInDocuments(
        @Param("tenantId") UUID tenantId,
        @Param("documentIds") List<UUID> documentIds,
        @Param("query") String query,
        @Param("topK") int topK
    );
}
