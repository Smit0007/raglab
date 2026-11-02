package com.raglab.infrastructure.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.UUID;

public final class TenantContextHolder {

    private TenantContextHolder() {}

    public static Optional<TenantPrincipal> getPrincipal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof TenantAuthenticationToken token) {
            return Optional.of(token.getTenantPrincipal());
        }
        return Optional.empty();
    }

    public static Optional<UUID> getTenantId() {
        return getPrincipal().map(TenantPrincipal::tenantId);
    }

    public static UUID getRequiredTenantId() {
        return getTenantId().orElseThrow(() ->
            new TenantAccessDeniedException("Authenticated tenant context is missing")
        );
    }
}

