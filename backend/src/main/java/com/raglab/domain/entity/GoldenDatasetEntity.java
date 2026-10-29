package com.raglab.domain.entity;

import jakarta.persistence.*;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "golden_datasets")
@IdClass(GoldenDatasetEntity.GoldenDatasetId.class)
public class GoldenDatasetEntity {

    public static class GoldenDatasetId implements Serializable {
        private UUID tenantId;
        private String id;
        private Integer version;

        public GoldenDatasetId() {}

        public GoldenDatasetId(UUID tenantId, String id, Integer version) {
            this.tenantId = tenantId;
            this.id = id;
            this.version = version;
        }

        public UUID getTenantId() { return tenantId; }
        public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public Integer getVersion() { return version; }
        public void setVersion(Integer version) { this.version = version; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            GoldenDatasetId that = (GoldenDatasetId) o;
            return Objects.equals(tenantId, that.tenantId) &&
                   Objects.equals(id, that.id) &&
                   Objects.equals(version, that.version);
        }

        @Override
        public int hashCode() {
            return Objects.hash(tenantId, id, version);
        }
    }

    @Id
    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Id
    @Column(nullable = false, length = 128)
    private String id;

    @Id
    @Column(nullable = false)
    private Integer version = 1;

    @Column(nullable = false)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "is_immutable", nullable = false)
    private Boolean isImmutable = false;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public GoldenDatasetEntity() {}

    public GoldenDatasetEntity(String id, Integer version, UUID tenantId, String name, String description) {
        this.id = id;
        this.version = (version != null && version > 0) ? version : 1;
        this.tenantId = tenantId;
        this.name = name;
        this.description = description;
        this.isImmutable = false;
        this.createdAt = Instant.now();
    }

    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Boolean getIsImmutable() { return isImmutable; }
    public void setIsImmutable(Boolean immutable) { isImmutable = immutable; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
