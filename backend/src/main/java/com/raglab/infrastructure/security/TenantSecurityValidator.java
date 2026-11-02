package com.raglab.infrastructure.security;

import com.raglab.domain.entity.TenantEntity;
import com.raglab.domain.repository.TenantRepository;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Optional;

@Component
public class TenantSecurityValidator {

    private static final Logger log = LoggerFactory.getLogger(TenantSecurityValidator.class);
    public static final String SEED_DEV_KEY_HASH = "default_dev_key_hash_001";

    private final TenantRepository tenantRepository;
    private final Environment environment;

    public TenantSecurityValidator(TenantRepository tenantRepository, Environment environment) {
        this.tenantRepository = tenantRepository;
        this.environment = environment;
    }

    @PostConstruct
    public void validateProductionSecurity() {
        String[] activeProfiles = environment.getActiveProfiles();
        boolean isProduction = Arrays.asList(activeProfiles).contains("prod");

        if (isProduction) {
            log.info("Validating production multi-tenant security requirements...");
            Optional<TenantEntity> devTenant = tenantRepository.findByApiKeyHash(SEED_DEV_KEY_HASH);
            if (devTenant.isPresent() && "ACTIVE".equals(devTenant.get().getStatus())) {
                throw new IllegalStateException("FATAL: Insecure development seed tenant key detected in production profile! Revoke seed key before deployment.");
            }
        }
    }
}

