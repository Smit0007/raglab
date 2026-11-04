package com.raglab.application.service.cache;

import com.raglab.domain.entity.IngestionOutboxEntity;
import com.raglab.domain.repository.IngestionOutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;
import java.util.UUID;

/**
 * Coordinates transaction-aware cache invalidation for multi-tenant RAG retrieval caching.
 * Ensures invalidation runs strictly after successful transaction commit,
 * and durably records outbox events for retry in case RCache invalidation fails or RCache is unavailable.
 */
@Service
public class TransactionalCacheInvalidationService {

    private static final Logger log = LoggerFactory.getLogger(TransactionalCacheInvalidationService.class);
    public static final String EVENT_TYPE_CACHE_INVALIDATE = "CACHE_TENANT_INVALIDATE";

    private final RCacheService rCacheService;
    private final IngestionOutboxRepository outboxRepository;

    public TransactionalCacheInvalidationService(
        RCacheService rCacheService,
        IngestionOutboxRepository outboxRepository
    ) {
        this.rCacheService = rCacheService;
        this.outboxRepository = outboxRepository;
    }

    /**
     * Schedules a tenant cache invalidation to run strictly after transaction commit.
     * Also writes a transactional outbox entry within the active PostgreSQL transaction
     * so that if RCache fails after commit, the background outbox worker can retry the invalidation.
     *
     * If no active transaction exists, executes immediately.
     */
    public void invalidateTenantAfterCommit(UUID tenantId) {
        if (tenantId == null) {
            return;
        }

        // 1. Durably record in transactional outbox if inside an active transaction
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            try {
                IngestionOutboxEntity outbox = new IngestionOutboxEntity(
                    tenantId,
                    EVENT_TYPE_CACHE_INVALIDATE,
                    Map.of("tenantId", tenantId.toString(), "action", "INCREMENT_GENERATION")
                );
                outboxRepository.save(outbox);
            } catch (Exception e) {
                log.warn("Failed to record cache invalidation outbox event for tenant {}: {}", tenantId, e.getMessage());
            }

            // 2. Register afterCommit synchronization
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    executeInvalidation(tenantId);
                }
            });
        } else {
            // No active transaction; execute directly
            executeInvalidation(tenantId);
        }
    }

    private void executeInvalidation(UUID tenantId) {
        try {
            if (rCacheService != null && rCacheService.isAvailable()) {
                rCacheService.invalidateTenant(tenantId);
            } else {
                log.warn("RCache unavailable during afterCommit invalidation for tenant {}. Relies on outbox relay retry.", tenantId);
            }
        } catch (Exception e) {
            log.warn("Error invalidating RCache after commit for tenant {}: {}", tenantId, e.getMessage());
        }
    }
}

