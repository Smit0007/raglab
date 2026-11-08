package com.raglab.api;

import com.raglab.application.dto.CreateDocumentRequest;
import com.raglab.application.dto.DocumentDetailResponse;
import com.raglab.application.dto.DocumentResponse;
import com.raglab.application.dto.DocumentUploadResponse;
import com.raglab.application.service.DocumentChunkService;
import com.raglab.application.service.DocumentService;
import com.raglab.application.service.ingestion.DocumentIngestionService;
import com.raglab.infrastructure.security.TenantAccessDeniedException;
import com.raglab.infrastructure.security.TenantContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/documents")
public class DocumentController {

    private final DocumentService documentService;
    private final DocumentIngestionService ingestionService;
    private final DocumentChunkService chunkService;

    public DocumentController(
        DocumentService documentService,
        DocumentIngestionService ingestionService,
        DocumentChunkService chunkService
    ) {
        this.documentService = documentService;
        this.ingestionService = ingestionService;
        this.chunkService = chunkService;
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DocumentUploadResponse> uploadDocument(
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId,
        @RequestParam("file") MultipartFile file
    ) {
        UUID authenticatedTenantId = TenantContextHolder.getRequiredTenantId();
        if (headerTenantId != null && !headerTenantId.equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }

        DocumentUploadResponse response = ingestionService.ingestDocument(authenticatedTenantId, file);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping
    public ResponseEntity<DocumentResponse> createDocument(
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId,
        @RequestBody CreateDocumentRequest request
    ) {
        UUID authenticatedTenantId = TenantContextHolder.getRequiredTenantId();
        if (headerTenantId != null && !headerTenantId.equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }
        if (request.tenantId() != null && !request.tenantId().equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }

        CreateDocumentRequest boundRequest = new CreateDocumentRequest(
            authenticatedTenantId,
            request.filename(),
            request.contentType(),
            request.fileSizeBytes(),
            request.fileHashSha256(),
            request.storagePath(),
            request.metadata()
        );

        DocumentResponse response = documentService.createDocument(boundRequest);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/{id}")
    public ResponseEntity<DocumentDetailResponse> getDocument(
        @PathVariable("id") UUID id,
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId
    ) {
        UUID authenticatedTenantId = TenantContextHolder.getRequiredTenantId();
        if (headerTenantId != null && !headerTenantId.equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }

        return documentService.getDocument(id, authenticatedTenantId)
            .map(doc -> {
                int totalChunks = chunkService.getChunksByDocumentId(id, authenticatedTenantId).size();
                Integer pageCount = null;
                if (doc.metadata() != null && doc.metadata().get("pageCount") instanceof Number n) {
                    pageCount = n.intValue();
                }
                return ResponseEntity.ok(new DocumentDetailResponse(
                    doc.id(),
                    doc.tenantId(),
                    doc.filename(),
                    doc.contentType(),
                    doc.fileSizeBytes(),
                    doc.status(),
                    doc.errorMessage(),
                    doc.metadata(),
                    pageCount,
                    totalChunks,
                    totalChunks,
                    doc.createdAt(),
                    doc.updatedAt()
                ));
            })
            .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping
    public ResponseEntity<List<DocumentDetailResponse>> listDocuments(
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId
    ) {
        UUID authenticatedTenantId = TenantContextHolder.getRequiredTenantId();
        if (headerTenantId != null && !headerTenantId.equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }

        List<DocumentResponse> documents = documentService.listDocuments(authenticatedTenantId);
        List<DocumentDetailResponse> details = documents.stream().map(doc -> {
            int totalChunks = chunkService.getChunksByDocumentId(doc.id(), authenticatedTenantId).size();
            Integer pageCount = null;
            if (doc.metadata() != null && doc.metadata().get("pageCount") instanceof Number n) {
                pageCount = n.intValue();
            }
            return new DocumentDetailResponse(
                doc.id(),
                doc.tenantId(),
                doc.filename(),
                doc.contentType(),
                doc.fileSizeBytes(),
                doc.status(),
                doc.errorMessage(),
                doc.metadata(),
                pageCount,
                totalChunks,
                totalChunks,
                doc.createdAt(),
                doc.updatedAt()
            );
        }).toList();

        return ResponseEntity.ok(details);
    }

    @PatchMapping("/{id}/metadata")
    public ResponseEntity<DocumentResponse> updateMetadata(
        @PathVariable("id") UUID id,
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId,
        @RequestBody Map<String, Object> metadata
    ) {
        UUID authenticatedTenantId = TenantContextHolder.getRequiredTenantId();
        if (headerTenantId != null && !headerTenantId.equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }

        try {
            DocumentResponse response = documentService.updateDocumentMetadata(id, authenticatedTenantId, metadata);
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteDocument(
        @PathVariable("id") UUID id,
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId
    ) {
        UUID authenticatedTenantId = TenantContextHolder.getRequiredTenantId();
        if (headerTenantId != null && !headerTenantId.equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }

        try {
            documentService.deleteDocument(id, authenticatedTenantId);
            return ResponseEntity.noContent().build();
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }
}
