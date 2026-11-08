package com.raglab.api;

import com.raglab.application.dto.VectorSearchRequest;
import com.raglab.application.dto.VectorSearchResult;
import com.raglab.application.service.VectorSearchService;
import com.raglab.infrastructure.security.TenantAccessDeniedException;
import com.raglab.infrastructure.security.TenantContextHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/search")
public class VectorSearchController {

    private final VectorSearchService vectorSearchService;

    public VectorSearchController(VectorSearchService vectorSearchService) {
        this.vectorSearchService = vectorSearchService;
    }

    @PostMapping("/vector")
    public ResponseEntity<List<VectorSearchResult>> searchVectors(
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId,
        @RequestBody VectorSearchRequest request
    ) {
        UUID authenticatedTenantId = TenantContextHolder.getRequiredTenantId();

        if (headerTenantId != null && !headerTenantId.equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }
        if (request.tenantId() != null && !request.tenantId().equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }

        VectorSearchRequest resolvedRequest = new VectorSearchRequest(
            authenticatedTenantId,
            request.queryVector(),
            request.topK(),
            request.minScore(),
            request.documentIds()
        );

        List<VectorSearchResult> results = vectorSearchService.search(resolvedRequest);
        return ResponseEntity.ok(results);
    }
}
