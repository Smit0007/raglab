package com.raglab.domain.entity;

import com.raglab.infrastructure.persistence.converter.JsonMapConverter;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "golden_qa_cases")
public class GoldenQaCaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "dataset_id", nullable = false, length = 128)
    private String datasetId;

    @Column(name = "dataset_version", nullable = false)
    private Integer datasetVersion = 1;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "case_key", nullable = false, length = 128)
    private String caseKey;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String question;

    @Column(name = "ground_truth", columnDefinition = "TEXT")
    private String groundTruth;

    @Column(name = "expected_chunk_ids", columnDefinition = "uuid[]")
    private UUID[] expectedChunkIds = new UUID[0];

    @Convert(converter = JsonMapConverter.class)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> metadata = new HashMap<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public GoldenQaCaseEntity() {}

    public GoldenQaCaseEntity(String datasetId, Integer datasetVersion, UUID tenantId, String caseKey,
                             String question, String groundTruth, UUID[] expectedChunkIds, Map<String, Object> metadata) {
        this.datasetId = datasetId;
        this.datasetVersion = (datasetVersion != null && datasetVersion > 0) ? datasetVersion : 1;
        this.tenantId = tenantId;
        this.caseKey = caseKey;
        this.question = question;
        this.groundTruth = groundTruth;
        this.expectedChunkIds = (expectedChunkIds != null) ? expectedChunkIds : new UUID[0];
        this.metadata = (metadata != null) ? metadata : new HashMap<>();
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public String getDatasetId() { return datasetId; }
    public void setDatasetId(String datasetId) { this.datasetId = datasetId; }
    public Integer getDatasetVersion() { return datasetVersion; }
    public void setDatasetVersion(Integer datasetVersion) { this.datasetVersion = datasetVersion; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public String getCaseKey() { return caseKey; }
    public void setCaseKey(String caseKey) { this.caseKey = caseKey; }
    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }
    public String getGroundTruth() { return groundTruth; }
    public void setGroundTruth(String groundTruth) { this.groundTruth = groundTruth; }
    public UUID[] getExpectedChunkIds() { return expectedChunkIds; }
    public void setExpectedChunkIds(UUID[] expectedChunkIds) { this.expectedChunkIds = expectedChunkIds; }
    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}

