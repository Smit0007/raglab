package com.raglab.domain.repository;

import com.raglab.domain.entity.EvaluationResultEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface EvaluationResultRepository extends JpaRepository<EvaluationResultEntity, UUID> {
    List<EvaluationResultEntity> findAllByRunIdOrderByCreatedAtAsc(UUID runId);

    @Query("""
        SELECT r FROM EvaluationResultEntity r
        JOIN ExperimentRunEntity e ON r.runId = e.id
        WHERE r.runId = :runId AND e.tenantId = :tenantId
        ORDER BY r.createdAt ASC
    """)
    List<EvaluationResultEntity> findAllByRunIdAndTenantId(@Param("runId") UUID runId, @Param("tenantId") UUID tenantId);
}
