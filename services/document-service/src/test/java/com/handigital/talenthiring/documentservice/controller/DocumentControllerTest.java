package com.handigital.talenthiring.documentservice.controller;

import com.handigital.talenthiring.documentservice.dto.DocumentDownloadResponse;
import com.handigital.talenthiring.documentservice.dto.DocumentResponse;
import com.handigital.talenthiring.documentservice.dto.DocumentUploadRequest;
import com.handigital.talenthiring.documentservice.exception.DocumentNotFoundException;
import com.handigital.talenthiring.documentservice.model.DocumentMetadata;
import com.handigital.talenthiring.documentservice.model.DocumentType;
import com.handigital.talenthiring.documentservice.security.AuthenticatedUser;
import com.handigital.talenthiring.documentservice.security.JwtService;
import com.handigital.talenthiring.documentservice.service.DocumentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Ported from application-service's own {@code DocumentControllerTest}.
 * Security filters are disabled here (this is a controller slice test); the
 * real JWT filter and {@code @PreAuthorize} gates are exercised separately in
 * {@code DocumentSecurityIntegrationTest}.
 */
@WebMvcTest(DocumentController.class)
@AutoConfigureMockMvc(addFilters = false)
class DocumentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JwtService jwtService;

    @MockitoBean
    private DocumentService documentService;

    private static final String TENANT_ID = "tenant-a";

    @BeforeEach
    void setUp() {
        AuthenticatedUser user = new AuthenticatedUser(
                1,
                "test.recruiter",
                "RECRUITER",
                TENANT_ID,
                Set.of("candidate.view", "candidate.edit")
        );
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null,
                        List.of(new SimpleGrantedAuthority("candidate.view"),
                                new SimpleGrantedAuthority("candidate.edit")))
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void uploadDocument_shouldReturnCreated() throws Exception {
        UUID docId = UUID.randomUUID();
        DocumentResponse response = new DocumentResponse();
        response.setDocumentId(docId);
        response.setTenantId(TENANT_ID);
        response.setOwnerType("APPLICATION");
        response.setOwnerId("app-123");
        response.setDocumentType(DocumentType.RESUME);
        response.setOriginalFilename("resume.pdf");
        response.setContentType("application/pdf");
        response.setFileSize(2048L);

        given(documentService.uploadDocument(eq(TENANT_ID), any(DocumentUploadRequest.class), any(byte[].class), any()))
                .willReturn(response);

        String json = """
                {
                    "ownerType": "APPLICATION",
                    "ownerId": "app-123",
                    "documentType": "RESUME",
                    "originalFilename": "resume.pdf",
                    "contentType": "application/pdf"
                }
                """;

        mockMvc.perform(post("/api/v1/documents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.documentId").value(docId.toString()))
                .andExpect(jsonPath("$.tenantId").value(TENANT_ID))
                .andExpect(jsonPath("$.documentType").value("RESUME"))
                .andExpect(jsonPath("$.originalFilename").value("resume.pdf"))
                .andExpect(jsonPath("$.fileSize").value(2048));
    }

    @Test
    void getMetadata_shouldReturnDocumentMetadata() throws Exception {
        UUID docId = UUID.randomUUID();
        DocumentResponse response = new DocumentResponse();
        response.setDocumentId(docId);
        response.setTenantId(TENANT_ID);
        response.setDocumentType(DocumentType.RESUME);
        response.setOriginalFilename("resume.pdf");
        response.setContentType("application/pdf");
        response.setFileSize(1024L);

        given(documentService.getDocumentMetadata(eq(TENANT_ID), eq(docId), any()))
                .willReturn(response);

        mockMvc.perform(get("/api/v1/documents/{documentId}", docId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentId").value(docId.toString()))
                .andExpect(jsonPath("$.documentType").value("RESUME"));
    }

    @Test
    void getMetadata_whenNotFound_shouldReturn404() throws Exception {
        UUID docId = UUID.randomUUID();
        given(documentService.getDocumentMetadata(eq(TENANT_ID), eq(docId), any()))
                .willThrow(new DocumentNotFoundException("Document not found: " + docId));

        mockMvc.perform(get("/api/v1/documents/{documentId}", docId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void downloadDocument_shouldReturnFileStreamWithAttachmentDisposition() throws Exception {
        UUID docId = UUID.randomUUID();
        DocumentMetadata metadata = new DocumentMetadata();
        metadata.setId(docId);
        metadata.setTenantId(TENANT_ID);
        metadata.setOriginalFilename("resume.pdf");
        metadata.setContentType("application/pdf");
        metadata.setFileSize(12L);

        DocumentDownloadResponse response = new DocumentDownloadResponse(
                metadata,
                new ByteArrayInputStream("test content".getBytes(StandardCharsets.UTF_8))
        );

        given(documentService.downloadDocument(eq(TENANT_ID), eq(docId), any()))
                .willReturn(response);

        mockMvc.perform(get("/api/v1/documents/{documentId}/download", docId))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"resume.pdf\""))
                .andExpect(content().contentType("application/pdf"))
                .andExpect(content().string("test content"));
    }

    @Test
    void viewDocument_shouldReturnFileStreamWithInlineDisposition() throws Exception {
        UUID docId = UUID.randomUUID();
        DocumentMetadata metadata = new DocumentMetadata();
        metadata.setId(docId);
        metadata.setTenantId(TENANT_ID);
        metadata.setOriginalFilename("resume.pdf");
        metadata.setContentType("application/pdf");
        metadata.setFileSize(12L);

        DocumentDownloadResponse response = new DocumentDownloadResponse(
                metadata,
                new ByteArrayInputStream("test content".getBytes(StandardCharsets.UTF_8))
        );

        given(documentService.downloadDocument(eq(TENANT_ID), eq(docId), any()))
                .willReturn(response);

        mockMvc.perform(get("/api/v1/documents/{documentId}/view", docId))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "inline; filename=\"resume.pdf\""))
                .andExpect(content().contentType("application/pdf"))
                .andExpect(content().string("test content"));
    }

    @Test
    void deleteDocument_shouldReturnNoContent() throws Exception {
        UUID docId = UUID.randomUUID();

        mockMvc.perform(delete("/api/v1/documents/{documentId}", docId))
                .andExpect(status().isNoContent());

        verify(documentService).deleteDocument(eq(TENANT_ID), eq(docId), any());
    }
}
