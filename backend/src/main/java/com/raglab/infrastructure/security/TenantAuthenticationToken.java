package com.raglab.infrastructure.security;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.Collection;
import java.util.stream.Collectors;

public class TenantAuthenticationToken extends AbstractAuthenticationToken {

    private final TenantPrincipal principal;
    private final String credentials;

    public TenantAuthenticationToken(TenantPrincipal principal, String credentials) {
        super(principal.roles().stream().map(SimpleGrantedAuthority::new).collect(Collectors.toList()));
        this.principal = principal;
        this.credentials = credentials;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return credentials;
    }

    @Override
    public Object getPrincipal() {
        return principal;
    }

    public TenantPrincipal getTenantPrincipal() {
        return principal;
    }
}

