package com.raglab.application.service.cache;

import com.raglab.infrastructure.telemetry.RaglabTelemetryService;
import com.raglab.rcache.client.RCacheClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Service layer abstraction over RCacheClient with fail-open semantics.
 */
@Service
public class RCacheService {

    private static final Logger log = LoggerFactory.getLogger(RCacheService.class);
    private final RCacheClient rCacheClient;
    private final RaglabTelemetryService telemetryService;

    public RCacheService(RCacheClient rCacheClient, RaglabTelemetryService telemetryService) {
        this.rCacheClient = rCacheClient;
        this.telemetryService = telemetryService;
    }

    public boolean put(String key, String value, long ttlSeconds) {
        long start = System.currentTimeMillis();
        try {
            boolean success = rCacheClient.set(key, value.getBytes(java.nio.charset.StandardCharsets.UTF_8), ttlSeconds);
            telemetryService.recordRCacheOperation("SET", success ? "SUCCESS" : "FAILURE", System.currentTimeMillis() - start);
            return success;
        } catch (Exception e) {
            telemetryService.recordRCacheOperation("SET", "FAILURE", System.currentTimeMillis() - start);
            log.warn("RCache put error for key '{}': {}", key, e.getMessage());
            return false;
        }
    }

    public Optional<String> get(String key) {
        long start = System.currentTimeMillis();
        try {
            Optional<String> val = rCacheClient.getString(key);
            telemetryService.recordRCacheOperation("GET", "SUCCESS", System.currentTimeMillis() - start);
            return val;
        } catch (Exception e) {
            telemetryService.recordRCacheOperation("GET", "FAILURE", System.currentTimeMillis() - start);
            log.warn("RCache get error for key '{}': {}", key, e.getMessage());
            return Optional.empty();
        }
    }

    public boolean delete(String key) {
        long start = System.currentTimeMillis();
        try {
            boolean success = rCacheClient.delete(key);
            telemetryService.recordRCacheOperation("DELETE", success ? "SUCCESS" : "FAILURE", System.currentTimeMillis() - start);
            return success;
        } catch (Exception e) {
            telemetryService.recordRCacheOperation("DELETE", "FAILURE", System.currentTimeMillis() - start);
            log.warn("RCache delete error for key '{}': {}", key, e.getMessage());
            return false;
        }
    }

    /**
     * Retrieves the tenant cache generation.
     * Returns an OptionalLong containing the generation if RCache is available and successfully read.
     * Returns OptionalLong.empty() if tenantId is null or if RCache threw an error/is unreachable,
     * signaling to the caller that the cache should be bypassed entirely rather than falling back to 0L.
     */
    public java.util.OptionalLong getTenantGeneration(java.util.UUID tenantId) {
        if (tenantId == null) {
            return java.util.OptionalLong.empty();
        }
        String versionKey = "rag:tenant:" + tenantId + ":v";
        try {
            Optional<String> val = rCacheClient.getString(versionKey);
            if (val.isPresent()) {
                return java.util.OptionalLong.of(Long.parseLong(val.get().trim()));
            }
            // Key has not been initialized yet in RCache -> valid initial generation 0
            return java.util.OptionalLong.of(0L);
        } catch (Exception e) {
            log.warn("RCache error reading generation for tenant '{}', bypassing cache: {}", tenantId, e.getMessage());
            return java.util.OptionalLong.empty();
        }
    }

    public long invalidateTenant(java.util.UUID tenantId) {
        if (tenantId == null) {
            return 0L;
        }
        String versionKey = "rag:tenant:" + tenantId + ":v";
        Long next = increment(versionKey);
        if (next != null) {
            log.info("Advanced cache generation for tenant {} to {}", tenantId, next);
            return next;
        }
        return 0L;
    }

    public Long increment(String key) {
        long start = System.currentTimeMillis();
        try {
            Long val = rCacheClient.incr(key);
            telemetryService.recordRCacheOperation("INCR", val != null ? "SUCCESS" : "FAILURE", System.currentTimeMillis() - start);
            return val;
        } catch (Exception e) {
            telemetryService.recordRCacheOperation("INCR", "FAILURE", System.currentTimeMillis() - start);
            log.warn("RCache increment error for key '{}': {}", key, e.getMessage());
            return null;
        }
    }

    public boolean isAvailable() {
        try {
            return "PONG".equalsIgnoreCase(rCacheClient.ping());
        } catch (Exception e) {
            return false;
        }
    }
}

