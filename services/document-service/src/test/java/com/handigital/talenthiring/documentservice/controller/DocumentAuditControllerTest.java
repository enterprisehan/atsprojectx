package com.handigital.talenthiring.documentservice.controller;

import com.handigital.talenthiring.documentservice.client.audit.AuditClient;
import com.handigital.talenthiring.documentservice.client.audit.AuditEventPayload;
import com.handigital.talenthiring.documentservice.dto.DocumentDownloadResponse;
import com.handigital.talenthiring.documentservice.dto.DocumentResponse;
import com.handigital.talenthiring.documentservice.dto.DocumentUploadRequest;
import com.handigital.talenthiring.documentservice.exception.DocumentTooLargeException;
import com.handigital.talenthiring.documentservice.exception.DuplicateDocumentException;
import com.handigital.talenthiring.documentservice.exception.UnsupportedDocumentContentException;
import com.handigital.talenthiring.documentservice.model.DocumentMetadata;
import com.handigital.talenthiring.documentservice.model.DocumentType;
import com.handigital.talenthiring.documentservice.security.AuthenticatedUser;
import com.handigital.talenthiring.documentservice.service.DocumentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.ByteArrayInputStream;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DocumentAuditControllerTest {

    @Mock
    private DocumentService documentService;

    @Mock
    private AuditClient auditClient;

    private DocumentController controller;

    private final AuthenticatedUser principal = new AuthenticatedUser(
            20, "recruiter@example.com", "STAFF", "tenant-doc-test", Set.of("candidate.view", "candidate.edit")
    );

    @BeforeEach
    void setUp() {
        controller = new DocumentController(documentService, auditClient);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.permissions().stream()
                        .map(p -> (org.springframework.security.core.GrantedAuthority) () -> p)
                        .toList())
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void uploadDocument_emitsDocumentUploadedAuditEvent() {
        UUID docId = UUID.randomUUID();
        DocumentUploadRequest request = new DocumentUploadRequest(
                "CANDIDATE", "101", DocumentType.RESUME, "resume.pdf", "application/pdf"
        );
        DocumentResponse mockResponse = new DocumentResponse();
        mockResponse.setDocumentId(docId);
        mockResponse.setTenantId("tenant-doc-test");
        mockResponse.setOriginalFilename("resume.pdf");

        when(documentService.uploadDocument(eq("tenant-doc-test"), any(), any(byte[].class), any())).thenReturn(mockResponse);

        DocumentResponse response = controller.uploadDocument(request);

        assertEquals(docId, response.getDocumentId());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("DOCUMENT_UPLOADED", payload.action());
        assertEquals("DOCUMENT", payload.module());
        assertEquals("document", payload.entityType());
        assertEquals(docId.toString(), payload.entityId());
        assertEquals("tenant-doc-test", payload.tenantId());
        assertEquals("resume.pdf", payload.newValue());
    }

    @Test
    void uploadDocument_whenUnsupportedContent_emitsFailedAuditEventAndThrows() {
        DocumentUploadRequest request = new DocumentUploadRequest(
                "CANDIDATE", "101", DocumentType.RESUME, "malicious.exe", "application/octet-stream"
        );
        when(documentService.uploadDocument(eq("tenant-doc-test"), any(), any(byte[].class), any()))
                .thenThrow(new UnsupportedDocumentContentException("Resume must be a well-formed PDF or DOCX file"));

        assertThrows(UnsupportedDocumentContentException.class, () -> controller.uploadDocument(request));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("DOCUMENT_UPLOAD_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals("DOCUMENT", payload.module());
        assertEquals("document", payload.entityType());
        assertEquals("tenant-doc-test", payload.tenantId());
        assertEquals(20, payload.actorId());
    }

    @Test
    void uploadDocument_whenDocumentTooLarge_emitsFailedAuditEventAndThrows() {
        DocumentUploadRequest request = new DocumentUploadRequest(
                "CANDIDATE", "101", DocumentType.RESUME, "huge.pdf", "application/pdf"
        );
        when(documentService.uploadDocument(eq("tenant-doc-test"), any(), any(byte[].class), any()))
                .thenThrow(new DocumentTooLargeException("Resume exceeds maximum allowed size of 10 MB"));

        assertThrows(DocumentTooLargeException.class, () -> controller.uploadDocument(request));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("DOCUMENT_UPLOAD_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
    }

    @Test
    void uploadDocument_whenDuplicateDocument_emitsFailedAuditEventAndThrows() {
        DocumentUploadRequest request = new DocumentUploadRequest(
                "APPLICATION", "app-101", DocumentType.RESUME, "resume.pdf", "application/pdf"
        );
        when(documentService.uploadDocument(eq("tenant-doc-test"), any(), any(byte[].class), any()))
                .thenThrow(new DuplicateDocumentException("This application already has a resume"));

        assertThrows(DuplicateDocumentException.class, () -> controller.uploadDocument(request));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("DOCUMENT_UPLOAD_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
    }

    @Test
    void downloadDocument_emitsDocumentAccessedAuditEvent() {
        UUID docId = UUID.randomUUID();
        DocumentMetadata metadata = new DocumentMetadata();
        metadata.setId(docId);
        metadata.setOriginalFilename("resume.pdf");
        metadata.setContentType("application/pdf");
        metadata.setFileSize(3L);

        DocumentDownloadResponse downloadResponse = new DocumentDownloadResponse(
                metadata,
                new ByteArrayInputStream(new byte[]{1, 2, 3})
        );

        when(documentService.downloadDocument(eq("tenant-doc-test"), eq(docId), any())).thenReturn(downloadResponse);

        ResponseEntity<Resource> response = controller.downloadDocument(docId);

        assertEquals(200, response.getStatusCode().value());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("DOCUMENT_ACCESSED", payload.action());
        assertEquals(docId.toString(), payload.entityId());
    }

    @Test
    void deleteDocument_emitsDocumentDeletedAuditEvent() {
        UUID docId = UUID.randomUUID();

        controller.deleteDocument(docId);

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("DOCUMENT_DELETED", payload.action());
        assertEquals(docId.toString(), payload.entityId());
    }
}
