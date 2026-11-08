package com.raglab.api;

import com.raglab.application.dto.ChunkResponse;
import com.raglab.application.dto.CreateChunkRequest;
import com.raglab.application.service.DocumentChunkService;
import com.raglab.infrastructure.security.TenantAccessDeniedException;
import com.raglab.infrastructure.security.TenantContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/chunks")
public class DocumentChunkController {

    private final DocumentChunkService chunkService;

    public DocumentChunkController(DocumentChunkService chunkService) {
        this.chunkService = chunkService;
    }

    @PostMapping
    public ResponseEntity<ChunkResponse> createChunk(
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId,
        @RequestBody CreateChunkRequest request
    ) {
        UUID authenticatedTenantId = TenantContextHolder.getRequiredTenantId();
        if (headerTenantId != null && !headerTenantId.equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }
        if (request.tenantId() != null && !request.tenantId().equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }

        CreateChunkRequest boundRequest = new CreateChunkRequest(
            request.documentId(),
            authenticatedTenantId,
            request.chunkIndex(),
            request.content(),
            request.tokenCount(),
            request.embedding(),
            request.metadata()
        );

        ChunkResponse response = chunkService.createChunk(boundRequest);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/{id}")
    public ResponseEntity<ChunkResponse> getChunk(
        @PathVariable("id") UUID id,
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId
    ) {
        UUID authenticatedTenantId = TenantContextHolder.getRequiredTenantId();
        if (headerTenantId != null && !headerTenantId.equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }

        return chunkService.getChunk(id, authenticatedTenantId)
            .map(ResponseEntity::ok)
            .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/document/{documentId}")
    public ResponseEntity<List<ChunkResponse>> getChunksByDocumentId(
        @PathVariable("documentId") UUID documentId,
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId
    ) {
        UUID authenticatedTenantId = TenantContextHolder.getRequiredTenantId();
        if (headerTenantId != null && !headerTenantId.equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }

        List<ChunkResponse> chunks = chunkService.getChunksByDocumentId(documentId, authenticatedTenantId);
        return ResponseEntity.ok(chunks);
    }

    @PutMapping("/{id}/embedding")
    public ResponseEntity<ChunkResponse> updateEmbedding(
        @PathVariable("id") UUID id,
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId,
        @RequestBody float[] embedding
    ) {
        UUID authenticatedTenantId = TenantContextHolder.getRequiredTenantId();
        if (headerTenantId != null && !headerTenantId.equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }

        try {
            ChunkResponse response = chunkService.updateEmbedding(id, authenticatedTenantId, embedding);
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }
}
