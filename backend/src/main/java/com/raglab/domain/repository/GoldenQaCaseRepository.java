package com.raglab.domain.repository;

import com.raglab.domain.entity.GoldenQaCaseEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface GoldenQaCaseRepository extends JpaRepository<GoldenQaCaseEntity, UUID> {
    List<GoldenQaCaseEntity> findAllByDatasetIdAndDatasetVersionAndTenantIdOrderByCreatedAtAsc(String datasetId, Integer datasetVersion, UUID tenantId);
    Optional<GoldenQaCaseEntity> findByDatasetIdAndDatasetVersionAndCaseKeyAndTenantId(String datasetId, Integer datasetVersion, String caseKey, UUID tenantId);
    long countByDatasetIdAndDatasetVersionAndTenantId(String datasetId, Integer datasetVersion, UUID tenantId);
}

