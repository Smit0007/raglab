package com.raglab.domain.repository;

import com.raglab.domain.entity.GoldenDatasetEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface GoldenDatasetRepository extends JpaRepository<GoldenDatasetEntity, GoldenDatasetEntity.GoldenDatasetId> {
    List<GoldenDatasetEntity> findAllByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<GoldenDatasetEntity> findByIdAndVersionAndTenantId(String id, Integer version, UUID tenantId);
    List<GoldenDatasetEntity> findAllByIdAndTenantIdOrderByVersionDesc(String id, UUID tenantId);
}

