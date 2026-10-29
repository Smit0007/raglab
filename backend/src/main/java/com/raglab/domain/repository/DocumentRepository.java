package com.raglab.domain.repository;

import com.raglab.domain.entity.DocumentEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface DocumentRepository extends JpaRepository<DocumentEntity, UUID> {
    List<DocumentEntity> findAllByTenantId(UUID tenantId);
    Page<DocumentEntity> findAllByTenantId(UUID tenantId, Pageable pageable);
    Page<DocumentEntity> findAllByTenantIdAndStatus(UUID tenantId, String status, Pageable pageable);
    Optional<DocumentEntity> findByIdAndTenantId(UUID id, UUID tenantId);
    Optional<DocumentEntity> findByTenantIdAndFileHashSha256(UUID tenantId, String fileHashSha256);

    @org.springframework.data.jpa.repository.Query("SELECT d FROM DocumentEntity d WHERE d.tenantId = :tenantId AND d.createdAt < :cutoff")
    List<DocumentEntity> findExpiredDocuments(@org.springframework.data.repository.query.Param("tenantId") UUID tenantId, @org.springframework.data.repository.query.Param("cutoff") java.time.Instant cutoff);

    @org.springframework.data.jpa.repository.Query("SELECT d FROM DocumentEntity d WHERE d.createdAt < :cutoff")
    List<DocumentEntity> findAllExpiredDocuments(@org.springframework.data.repository.query.Param("cutoff") java.time.Instant cutoff);
}
