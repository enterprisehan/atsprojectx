package com.handigital.talenthiring.documentservice.controller;

import com.handigital.talenthiring.documentservice.client.audit.AuditClient;
import com.handigital.talenthiring.documentservice.client.audit.AuditEventPayload;
import com.handigital.talenthiring.documentservice.exception.DocumentTooLargeException;
import com.handigital.talenthiring.documentservice.exception.DuplicateDocumentException;
import com.handigital.talenthiring.documentservice.exception.UnsupportedDocumentContentException;
import com.handigital.talenthiring.documentservice.dto.InternalResumeUploadRequest;
import com.handigital.talenthiring.documentservice.exception.DocumentAccessDeniedException;
import com.handigital.talenthiring.documentservice.security.ApplicationServiceTokenVerifier;
import com.handigital.talenthiring.documentservice.security.ServicePrincipal;
import com.handigital.talenthiring.documentservice.service.ApplicationResumeUpload;
import com.handigital.talenthiring.documentservice.service.ApplicationResumeIntake;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/**
 * Stores the resume of one application, for Application Service only
 * (InternalSecurityConfig: an Application Service token with scope
 * document.application-resume:write). This is not a general upload API:
 *
 * - tenant = the token's tenantId; application = the token's eventId. The
 *   path's applicationId must equal it exactly, so a token cannot be spent on
 *   another application. Nothing in the body can name a tenant or owner.
 * - ownerType is always APPLICATION and documentType always RESUME.
 * - The file type is detected from its bytes (PDF or DOCX only; DOC is refused).
 * - At most one resume per application through this endpoint (409 after).
 * - The response is the new documentId only; no metadata, no download.
 *
 * There is no compensating delete here: if Application Service fails after
 * this call succeeds, the document stays (see DocumentServiceImpl). Neither
 * the token nor the file content is logged.
 */
@RestController
public class InternalApplicationResumeController {

    public static final String APPLICATION_RESUME_PATH = "/internal/v1/applications/{applicationId}/resume";
    static final String UPLOADED_BY_PREFIX = "service:";

    private final ApplicationResumeIntake intake;
    private final boolean enabled;
    private final AuditClient auditClient;

    public InternalApplicationResumeController(
            ApplicationResumeIntake intake,
            @Value("${" + ApplicationServiceTokenVerifier.ENABLED_PROPERTY + ":false}") boolean enabled) {
        this(intake, enabled, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public InternalApplicationResumeController(
            ApplicationResumeIntake intake,
            @Value("${" + ApplicationServiceTokenVerifier.ENABLED_PROPERTY + ":false}") boolean enabled,
            @org.springframework.beans.factory.annotation.Autowired(required = false) AuditClient auditClient) {
        this.intake = intake;
        this.enabled = enabled;
        this.auditClient = auditClient;
    }

    @PostMapping(value = APPLICATION_RESUME_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> uploadApplicationResume(
            @AuthenticationPrincipal ServicePrincipal caller,
            @PathVariable String applicationId,
            @Valid @RequestBody InternalResumeUploadRequest request) {
        // Defense in depth: InternalSecurityConfig already denies everything when disabled.
        if (!enabled) {
            throw new DocumentAccessDeniedException("The internal resume upload is disabled");
        }
        if (caller == null) {
            throw new InsufficientAuthenticationException("Not authenticated.");
        }
        if (!caller.applicationId().toString().equals(applicationId)) {
            throw new DocumentAccessDeniedException("The service token is not bound to this application");
        }
        if (!request.unexpectedProperties().isEmpty()) {
            throw new IllegalArgumentException(
                    "Unsupported request properties: " + String.join(", ", request.unexpectedProperties()));
        }

        ApplicationResumeUpload stored;
        try {
            stored = intake.upload(
                    caller.tenantId(),
                    caller.applicationId(),
                    request.getOriginalFilename(),
                    request.getData(),
                    UPLOADED_BY_PREFIX + caller.serviceName());
        } catch (UnsupportedDocumentContentException | DocumentTooLargeException | DuplicateDocumentException ex) {
            if (auditClient != null) {
                auditClient.emitFailure(AuditEventPayload.builder()
                        .action("DOCUMENT_UPLOAD_FAILED")
                        .outcome("FAILED")
                        .module("DOCUMENT")
                        .entityType("document")
                        .actorName(UPLOADED_BY_PREFIX + caller.serviceName())
                        .actorRole("SERVICE")
                        .tenantId(caller.tenantId())
                        .reason(ex.getMessage())
                        .detail("Internal resume upload failed: " + ex.getMessage())
                        .sourceService("document-service")
                        .build());
            }
            throw ex;
        }

        // 201 for a new upload; 200 + replayed for the same bytes sent again
        // (a retry after a lost response) — same id, nothing written.
        if (stored.replayed()) {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(Map.of("documentId", stored.documentId(), "replayed", true));
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(Map.of("documentId", stored.documentId()));
    }
}
