package com.handigital.talenthiring.documentservice.controller;

import com.handigital.talenthiring.documentservice.client.audit.AuditClient;
import com.handigital.talenthiring.documentservice.client.audit.AuditEventPayload;

import com.handigital.talenthiring.documentservice.dto.DocumentDownloadResponse;
import com.handigital.talenthiring.documentservice.dto.DocumentResponse;
import com.handigital.talenthiring.documentservice.dto.DocumentUploadRequest;
import com.handigital.talenthiring.documentservice.exception.DocumentTooLargeException;
import com.handigital.talenthiring.documentservice.exception.DuplicateDocumentException;
import com.handigital.talenthiring.documentservice.exception.UnsupportedDocumentContentException;
import com.handigital.talenthiring.documentservice.model.DocumentType;
import com.handigital.talenthiring.documentservice.security.AuthenticatedUser;
import com.handigital.talenthiring.documentservice.service.DocumentService;
import jakarta.validation.Valid;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Same 6 endpoints, same request/response shapes as application-service's
 * original {@code document.controller.DocumentController}, plus a new
 * {@code /view} endpoint (inline disposition, for browser preview — see
 * {@link #viewDocument}). Identity/tenant come from a JWT this service
 * validates itself; authorization is no longer a single hard-coded
 * {@code candidate.view}/{@code candidate.edit} pair — it is resolved per
 * document from the caller's actual JWT permissions against the document's
 * {@code ownerType} (see {@code DocumentOwnerAuthorization}), so CANDIDATE,
 * APPLICATION, JOB and OFFER-owned documents are each gated correctly
 * instead of all being funneled through candidate.* permissions.
 */
@RestController
@RequestMapping("/api/v1/documents")
public class DocumentController {

    private final DocumentService documentService;
    private final AuditClient auditClient;

    public DocumentController(DocumentService documentService) {
        this(documentService, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public DocumentController(DocumentService documentService,
                              @org.springframework.beans.factory.annotation.Autowired(required = false) AuditClient auditClient) {
        this.documentService = documentService;
        this.auditClient = auditClient;
    }

    /**
     * Upload document via JSON payload (supporting base64 data).
     *
     * POST /api/v1/documents
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentResponse uploadDocument(
            @Valid @RequestBody DocumentUploadRequest request
    ) {
        String tenantId = getCurrentTenantId();
        AuthenticatedUser user = getAuthenticatedUser();
        if (request.getUploadedBy() == null && user != null) {
            request.setUploadedBy(user.username());
        }

        byte[] content = new byte[0];
        if (request.getData() != null && !request.getData().isBlank()) {
            content = Base64.getDecoder().decode(request.getData());
        }

        try {
            DocumentResponse response = documentService.uploadDocument(tenantId, request, content, getCallerPermissions());
            if (auditClient != null) {
                auditClient.emit(AuditEventPayload.builder()
                        .action("DOCUMENT_UPLOADED")
                        .module("DOCUMENT")
                        .entityType("document")
                        .entityId(response.getDocumentId() != null ? response.getDocumentId().toString() : null)
                        .actorId(user != null ? user.userId() : null)
                        .actorName(resolveActorName(user))
                        .actorRole(resolveActorRole(user))
                        .tenantId(tenantId)
                        .newValue(response.getOriginalFilename())
                        .sourceService("document-service")
                        .detail("Document uploaded: " + response.getOriginalFilename())
                        .build());
            }
            return response;
        } catch (UnsupportedDocumentContentException | DocumentTooLargeException | DuplicateDocumentException ex) {
            if (auditClient != null) {
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("DOCUMENT_UPLOAD_FAILED")
                        .outcome("FAILED")
                        .module("DOCUMENT")
                        .entityType("document")
                        .actorId(user != null ? user.userId() : null)
                        .actorName(resolveActorName(user))
                        .actorRole(resolveActorRole(user))
                        .tenantId(tenantId)
                        .reason(ex.getMessage())
                        .detail("Document upload failed: " + ex.getMessage())
                        .sourceService("document-service")
                        .build());
            }
            throw ex;
        }
    }

    /**
     * Upload document via multipart/form-data.
     *
     * POST /api/v1/documents/upload
     */
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentResponse uploadMultipartDocument(
            @RequestParam("file") MultipartFile file,
            @RequestParam("documentType") DocumentType documentType,
            @RequestParam("ownerType") String ownerType,
            @RequestParam("ownerId") String ownerId
    ) throws IOException {
        String tenantId = getCurrentTenantId();
        AuthenticatedUser user = getAuthenticatedUser();

        DocumentUploadRequest request = new DocumentUploadRequest(
                ownerType,
                ownerId,
                documentType,
                file.getOriginalFilename() != null ? file.getOriginalFilename() : "document.bin",
                file.getContentType() != null ? file.getContentType() : "application/octet-stream"
        );
        if (user != null) {
            request.setUploadedBy(user.username());
        }

        try {
            DocumentResponse response = documentService.uploadDocument(
                    tenantId, request, file.getInputStream(), file.getSize(), getCallerPermissions());
            if (auditClient != null) {
                auditClient.emit(AuditEventPayload.builder()
                        .action("DOCUMENT_UPLOADED")
                        .module("DOCUMENT")
                        .entityType("document")
                        .entityId(response.getDocumentId() != null ? response.getDocumentId().toString() : null)
                        .actorId(user != null ? user.userId() : null)
                        .actorName(resolveActorName(user))
                        .actorRole(resolveActorRole(user))
                        .tenantId(tenantId)
                        .newValue(response.getOriginalFilename())
                        .sourceService("document-service")
                        .detail("Document uploaded via multipart: " + response.getOriginalFilename())
                        .build());
            }
            return response;
        } catch (UnsupportedDocumentContentException | DocumentTooLargeException | DuplicateDocumentException ex) {
            if (auditClient != null) {
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("DOCUMENT_UPLOAD_FAILED")
                        .outcome("FAILED")
                        .module("DOCUMENT")
                        .entityType("document")
                        .actorId(user != null ? user.userId() : null)
                        .actorName(resolveActorName(user))
                        .actorRole(resolveActorRole(user))
                        .tenantId(tenantId)
                        .reason(ex.getMessage())
                        .detail("Document upload failed: " + ex.getMessage())
                        .sourceService("document-service")
                        .build());
            }
            throw ex;
        }
    }

    /**
     * Get document metadata by document ID.
     *
     * GET /api/v1/documents/{documentId}
     */
    @GetMapping("/{documentId}")
    public DocumentResponse getMetadata(
            @PathVariable UUID documentId
    ) {
        String tenantId = getCurrentTenantId();
        return documentService.getDocumentMetadata(tenantId, documentId, getCallerPermissions());
    }

    /**
     * Browser preview of the document. Same lookup/security/storage
     * resolution as {@link #downloadDocument} — the only difference is
     * {@code Content-Disposition: inline} instead of {@code attachment}.
     *
     * GET /api/v1/documents/{documentId}/view
     */
    @GetMapping("/{documentId}/view")
    public ResponseEntity<Resource> viewDocument(
            @PathVariable UUID documentId
    ) {
        return respondWithDocument(documentId, ContentDisposition.inline());
    }

    /**
     * Download document file by document ID.
     *
     * GET /api/v1/documents/{documentId}/download
     */
    @GetMapping("/{documentId}/download")
    public ResponseEntity<Resource> downloadDocument(
            @PathVariable UUID documentId
    ) {
        return respondWithDocument(documentId, ContentDisposition.attachment());
    }

    /**
     * Shared by {@link #viewDocument} and {@link #downloadDocument}:
     * documentId -> tenant-scoped metadata -> permission check -> storageKey
     * -> physical bytes. Never accepts a filesystem path from the caller.
     */
    private ResponseEntity<Resource> respondWithDocument(UUID documentId, ContentDisposition.Builder disposition) {
        String tenantId = getCurrentTenantId();
        DocumentDownloadResponse response = documentService.downloadDocument(tenantId, documentId, getCallerPermissions());
        if (auditClient != null) {
            AuthenticatedUser user = getAuthenticatedUser();
            auditClient.emit(AuditEventPayload.builder()
                    .action("DOCUMENT_ACCESSED")
                    .module("DOCUMENT")
                    .entityType("document")
                    .entityId(documentId.toString())
                    .actorId(user != null ? user.userId() : null)
                    .actorName(resolveActorName(user))
                    .actorRole(resolveActorRole(user))
                    .tenantId(tenantId)
                    .detail("Document accessed/downloaded: " + response.getOriginalFilename())
                    .build());
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentDisposition(disposition.filename(response.getOriginalFilename()).build());
        headers.setContentType(MediaType.parseMediaType(response.getContentType()));
        headers.setContentLength(response.getFileSize());

        return ResponseEntity.ok()
                .headers(headers)
                .body(new InputStreamResource(response.getInputStream()));
    }

    /**
     * Get all documents for a given owner.
     *
     * GET /api/v1/documents/owners/{ownerType}/{ownerId}
     */
    @GetMapping("/owners/{ownerType}/{ownerId}")
    public List<DocumentResponse> getDocumentsByOwner(
            @PathVariable String ownerType,
            @PathVariable String ownerId
    ) {
        String tenantId = getCurrentTenantId();
        return documentService.getDocumentsByOwner(tenantId, ownerType, ownerId, getCallerPermissions());
    }

    /**
     * Delete document by document ID.
     *
     * DELETE /api/v1/documents/{documentId}
     */
    @DeleteMapping("/{documentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDocument(
            @PathVariable UUID documentId
    ) {
        String tenantId = getCurrentTenantId();
        documentService.deleteDocument(tenantId, documentId, getCallerPermissions());
        if (auditClient != null) {
            AuthenticatedUser user = getAuthenticatedUser();
            auditClient.emit(AuditEventPayload.builder()
                    .action("DOCUMENT_DELETED")
                    .module("DOCUMENT")
                    .entityType("document")
                    .entityId(documentId.toString())
                    .actorId(user != null ? user.userId() : null)
                    .actorName(resolveActorName(user))
                    .actorRole(resolveActorRole(user))
                    .tenantId(tenantId)
                    .detail("Document deleted (id=" + documentId + ")")
                    .build());
        }
    }

    private AuthenticatedUser getAuthenticatedUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return user;
        }
        return null;
    }

    private String getCurrentTenantId() {
        AuthenticatedUser user = getAuthenticatedUser();
        if (user == null || user.tenantId() == null || user.tenantId().isBlank()) {
            throw new IllegalStateException("Authenticated user with valid tenant is required");
        }
        return user.tenantId();
    }

    private Set<String> getCallerPermissions() {
        AuthenticatedUser user = getAuthenticatedUser();
        return user == null ? Set.of() : user.permissions();
    }
    private String resolveActorName(AuthenticatedUser user) {
        if (user == null) return "system";
        if (user.username() != null && !user.username().isBlank()) return user.username();
        return user.userId() != null ? "User #" + user.userId() : "system";
    }

    private String resolveActorRole(AuthenticatedUser user) {
        if (user == null || user.userType() == null || user.userType().isBlank()) return "SYSTEM";
        return user.userType();
    }
}