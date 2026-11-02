package com.raglab.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.raglab.domain.entity.TenantEntity;
import com.raglab.domain.repository.TenantRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;

public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyAuthenticationFilter.class);

    private final TenantRepository tenantRepository;
    private final ObjectMapper objectMapper;

    public ApiKeyAuthenticationFilter(TenantRepository tenantRepository, ObjectMapper objectMapper) {
        this.tenantRepository = tenantRepository;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        String path = request.getRequestURI();

        // 1. Skip non-API routes (Actuator public endpoints, preflight OPTIONS handled elsewhere)
        if (!path.startsWith("/api/v1/")) {
            filterChain.doFilter(request, response);
            return;
        }

        // 2. Extract API Key from X-API-Key or Authorization: Bearer
        String rawApiKey = extractApiKey(request);
        if (rawApiKey == null || rawApiKey.isBlank()) {
            sendErrorResponse(response, HttpStatus.UNAUTHORIZED, "Valid API key is required");
            return;
        }

        // 3. Hash API key using SHA-256
        String keyHash = hashKey(rawApiKey);
        Optional<TenantEntity> tenantOpt = tenantRepository.findActiveByApiKeyHash(keyHash, Instant.now());

        if (tenantOpt.isEmpty()) {
            sendErrorResponse(response, HttpStatus.UNAUTHORIZED, "Invalid, revoked, or expired API key");
            return;
        }

        TenantEntity tenant = tenantOpt.get();
        UUID authenticatedTenantId = tenant.getId();

        // 4. Optional assertion validation: If client passes X-Tenant-ID header or body parameter, verify match
        String headerTenantId = request.getHeader("X-Tenant-ID");
        if (headerTenantId != null && !headerTenantId.isBlank()) {
            try {
                UUID assertedId = UUID.fromString(headerTenantId.trim());
                if (!assertedId.equals(authenticatedTenantId)) {
                    sendErrorResponse(response, HttpStatus.FORBIDDEN, "Tenant identity mismatch: supplied tenant ID does not match authenticated credentials");
                    return;
                }
            } catch (IllegalArgumentException e) {
                sendErrorResponse(response, HttpStatus.FORBIDDEN, "Invalid X-Tenant-ID format");
                return;
            }
        }

        // 5. Establish authenticated TenantPrincipal
        Set<String> roles = new HashSet<>();
        roles.add("ROLE_TENANT");
        if ("Default Workspace".equalsIgnoreCase(tenant.getName())) {
            roles.add("ROLE_ADMIN");
        }

        TenantPrincipal principal = new TenantPrincipal(authenticatedTenantId, tenant.getName(), roles);
        TenantAuthenticationToken authentication = new TenantAuthenticationToken(principal, keyHash);
        SecurityContextHolder.getContext().setAuthentication(authentication);

        try {
            filterChain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private String extractApiKey(HttpServletRequest request) {
        String key = request.getHeader("X-API-Key");
        if (key != null && !key.isBlank()) {
            return key.trim();
        }
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return authHeader.substring(7).trim();
        }
        return null;
    }

    public static String hashKey(String rawKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(rawKey.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hashBytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 algorithm unavailable", e);
        }
    }

    private void sendErrorResponse(HttpServletResponse response, HttpStatus status, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        Map<String, Object> body = Map.of(
            "timestamp", Instant.now().toString(),
            "status", status.value(),
            "error", status.getReasonPhrase(),
            "message", message
        );
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}

