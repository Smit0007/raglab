package com.raglab.api;

import com.raglab.application.dto.RetrievalQueryRequest;
import com.raglab.application.dto.RetrievalQueryResponse;
import com.raglab.application.service.RagRetrievalService;
import com.raglab.application.service.security.ContentGuardrailService;
import com.raglab.infrastructure.security.TenantAccessDeniedException;
import com.raglab.infrastructure.security.TenantContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/query")
public class QueryController {

    private final RagRetrievalService ragRetrievalService;
    private final ContentGuardrailService guardrailService;

    public QueryController(RagRetrievalService ragRetrievalService, ContentGuardrailService guardrailService) {
        this.ragRetrievalService = ragRetrievalService;
        this.guardrailService = guardrailService;
    }

    @PostMapping
    public ResponseEntity<?> executeQuery(
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId,
        @RequestBody RetrievalQueryRequest request
    ) {
        UUID authenticatedTenantId = TenantContextHolder.getRequiredTenantId();

        if (headerTenantId != null && !headerTenantId.equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch: supplied header does not match authenticated credentials");
        }
        if (request.tenantId() != null && !request.tenantId().equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch: supplied body tenantId does not match authenticated credentials");
        }

        // Enterprise Security Guardrail: Scan for prompt injection attacks
        ContentGuardrailService.InjectionScanResult scanResult = guardrailService.scanPromptInjection(request.query());
        if (scanResult.isMalicious()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(java.util.Map.of(
                    "status", 400,
                    "error", "Bad Request",
                    "message", "Adversarial prompt injection pattern detected and blocked by security guardrails"
                ));
        }

        RetrievalQueryRequest resolvedRequest = new RetrievalQueryRequest(
            authenticatedTenantId,
            request.query(),
            request.queryVector(),
            request.retrievalStrategy(),
            request.topK(),
            request.minScore(),
            request.documentIds(),
            request.model(),
            request.temperature(),
            request.useCache()
        );

        RetrievalQueryResponse response = ragRetrievalService.executeQuery(resolvedRequest);
        return ResponseEntity.ok(response);
    }
}
