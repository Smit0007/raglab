package com.raglab.domain.repository;

import com.raglab.domain.entity.TenantEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface TenantRepository extends JpaRepository<TenantEntity, UUID> {
    Optional<TenantEntity> findByApiKeyHash(String apiKeyHash);

    @Query("""
        SELECT t FROM TenantEntity t
        WHERE (t.apiKeyHash = :hash OR (t.apiKeyHashSecondary = :hash AND (t.secondaryExpiresAt IS NULL OR t.secondaryExpiresAt > :now)))
          AND t.status = 'ACTIVE'
    """)
    Optional<TenantEntity> findActiveByApiKeyHash(@Param("hash") String hash, @Param("now") Instant now);
}
