package com.raglab.application.service.evaluation;

import com.raglab.domain.entity.GoldenDatasetEntity;
import com.raglab.domain.entity.GoldenQaCaseEntity;
import com.raglab.domain.repository.GoldenDatasetRepository;
import com.raglab.domain.repository.GoldenQaCaseRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Manages Golden QA datasets and test cases. Ensures dataset version immutability
 * once a dataset is evaluated or locked.
 */
@Service
public class GoldenDatasetService {

    private final GoldenDatasetRepository datasetRepository;
    private final GoldenQaCaseRepository qaCaseRepository;

    public GoldenDatasetService(
        GoldenDatasetRepository datasetRepository,
        GoldenQaCaseRepository qaCaseRepository
    ) {
        this.datasetRepository = datasetRepository;
        this.qaCaseRepository = qaCaseRepository;
    }

    @Transactional
    public GoldenDatasetEntity createDataset(UUID tenantId, String datasetId, Integer version, String name, String description) {
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId is required");
        }
        if (datasetId == null || datasetId.isBlank()) {
            throw new IllegalArgumentException("datasetId cannot be empty");
        }

        int targetVersion = (version != null && version > 0) ? version : 1;
        Optional<GoldenDatasetEntity> existing = datasetRepository.findByIdAndVersionAndTenantId(datasetId, targetVersion, tenantId);
        if (existing.isPresent()) {
            throw new IllegalStateException("Golden dataset " + datasetId + " v" + targetVersion + " already exists for tenant");
        }

        GoldenDatasetEntity entity = new GoldenDatasetEntity(
            datasetId,
            targetVersion,
            tenantId,
            (name != null && !name.isBlank()) ? name : datasetId,
            description
        );
        return datasetRepository.save(entity);
    }

    @Transactional
    public GoldenQaCaseEntity addCase(
        UUID tenantId,
        String datasetId,
        Integer version,
        String caseKey,
        String question,
        String groundTruth,
        List<UUID> expectedChunkIds,
        Map<String, Object> metadata
    ) {
        if (tenantId == null) throw new IllegalArgumentException("tenantId is required");
        if (datasetId == null || datasetId.isBlank()) throw new IllegalArgumentException("datasetId cannot be blank");
        if (caseKey == null || caseKey.isBlank()) throw new IllegalArgumentException("caseKey cannot be blank");
        if (question == null || question.isBlank()) throw new IllegalArgumentException("question cannot be blank");

        int targetVersion = (version != null && version > 0) ? version : 1;
        GoldenDatasetEntity dataset = datasetRepository.findByIdAndVersionAndTenantId(datasetId, targetVersion, tenantId)
            .orElseGet(() -> createDataset(tenantId, datasetId, targetVersion, datasetId, "Auto-created dataset"));

        if (Boolean.TRUE.equals(dataset.getIsImmutable())) {
            throw new IllegalStateException("Dataset " + datasetId + " v" + targetVersion + " is immutable and cannot be modified.");
        }

        UUID[] chunkArray = (expectedChunkIds != null) ? expectedChunkIds.toArray(new UUID[0]) : new UUID[0];

        GoldenQaCaseEntity qaCase = new GoldenQaCaseEntity(
            datasetId,
            targetVersion,
            tenantId,
            caseKey,
            question,
            groundTruth,
            chunkArray,
            metadata
        );

        return qaCaseRepository.save(qaCase);
    }

    @Transactional(readOnly = true)
    public List<GoldenDatasetEntity> listDatasets(UUID tenantId) {
        if (tenantId == null) throw new IllegalArgumentException("tenantId is required");
        return datasetRepository.findAllByTenantIdOrderByCreatedAtDesc(tenantId);
    }

    @Transactional(readOnly = true)
    public List<GoldenQaCaseEntity> getCases(UUID tenantId, String datasetId, Integer version) {
        if (tenantId == null) throw new IllegalArgumentException("tenantId is required");
        int targetVersion = (version != null && version > 0) ? version : 1;
        return qaCaseRepository.findAllByDatasetIdAndDatasetVersionAndTenantIdOrderByCreatedAtAsc(datasetId, targetVersion, tenantId);
    }

    @Transactional
    public void markImmutable(UUID tenantId, String datasetId, Integer version) {
        if (tenantId == null) throw new IllegalArgumentException("tenantId is required");
        int targetVersion = (version != null && version > 0) ? version : 1;
        datasetRepository.findByIdAndVersionAndTenantId(datasetId, targetVersion, tenantId).ifPresent(ds -> {
            ds.setIsImmutable(true);
            datasetRepository.save(ds);
        });
    }
}

