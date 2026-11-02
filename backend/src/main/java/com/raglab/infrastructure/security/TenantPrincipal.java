package com.raglab.infrastructure.security;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record TenantPrincipal(
    UUID tenantId,
    String tenantName,
    Set<String> roles
) {
    public TenantPrincipal {
        Objects.requireNonNull(tenantId, "tenantId cannot be null");
        Objects.requireNonNull(tenantName, "tenantName cannot be null");
        roles = (roles != null) ? Set.copyOf(roles) : Set.of("ROLE_TENANT");
    }
}

