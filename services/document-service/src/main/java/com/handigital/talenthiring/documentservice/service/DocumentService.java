package com.handigital.talenthiring.documentservice.service;

import com.handigital.talenthiring.documentservice.dto.DocumentDownloadResponse;
import com.handigital.talenthiring.documentservice.dto.DocumentResponse;
import com.handigital.talenthiring.documentservice.dto.DocumentUploadRequest;

import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface DocumentService {

    DocumentResponse uploadDocument(String tenantId, DocumentUploadRequest request, InputStream inputStream,
                                     long fileSize, Set<String> callerPermissions);

    DocumentResponse uploadDocument(String tenantId, DocumentUploadRequest request, byte[] content,
                                     Set<String> callerPermissions);

    DocumentDownloadResponse downloadDocument(String tenantId, UUID documentId, Set<String> callerPermissions);

    DocumentResponse getDocumentMetadata(String tenantId, UUID documentId, Set<String> callerPermissions);

    List<DocumentResponse> getDocumentsByOwner(String tenantId, String ownerType, String ownerId,
                                                Set<String> callerPermissions);

    void deleteDocument(String tenantId, UUID documentId, Set<String> callerPermissions);

    boolean validateDocumentBelongsToTenant(String tenantId, UUID documentId);

    /**
     * The internal, service-token-only store of one application's resume.
     * {@code tenantId} and {@code applicationId} must come from the verified
     * service token, never from the request, and {@code resume} from
     * ApplicationResumeIntake (decoded, structurally checked and
     * malware-scanned BEFORE this transaction starts). Not gated by
     * DocumentOwnerAuthorization (there is no user and no permission set):
     * the endpoint's scope is the authorization, and owner type and document
     * type are fixed to APPLICATION / RESUME.
     */
    ApplicationResumeUpload storeApplicationResume(String tenantId, UUID applicationId, ValidatedResume resume,
                                                   String uploadedBy);
}
