package com.handigital.talenthiring.documentservice.service;

import com.handigital.talenthiring.documentservice.dto.DocumentDownloadResponse;
import com.handigital.talenthiring.documentservice.dto.DocumentResponse;
import com.handigital.talenthiring.documentservice.dto.DocumentUploadRequest;
import com.handigital.talenthiring.documentservice.exception.DocumentAccessDeniedException;
import com.handigital.talenthiring.documentservice.exception.DocumentNotFoundException;
import com.handigital.talenthiring.documentservice.exception.DocumentStorageException;
import com.handigital.talenthiring.documentservice.exception.DocumentUploadInProgressException;
import com.handigital.talenthiring.documentservice.exception.DuplicateDocumentException;
import com.handigital.talenthiring.documentservice.model.DocumentMetadata;
import com.handigital.talenthiring.documentservice.model.DocumentType;
import com.handigital.talenthiring.documentservice.repository.DocumentMetadataRepository;
import com.handigital.talenthiring.documentservice.storage.DocumentStorageProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Ported verbatim from application-service's {@code document.service.DocumentServiceImpl}
 * — same upload/download/metadata/delete/validate behavior, same checksum and
 * storage-key scheme, same compensating cleanup on a failed metadata write.
 */
@Service
@Transactional
public class DocumentServiceImpl implements DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentServiceImpl.class);

    private final DocumentMetadataRepository metadataRepository;
    private final DocumentStorageProvider storageProvider;

    public DocumentServiceImpl(DocumentMetadataRepository metadataRepository, DocumentStorageProvider storageProvider) {
        this.metadataRepository = metadataRepository;
        this.storageProvider = storageProvider;
    }

    @Override
    public DocumentResponse uploadDocument(String tenantId, DocumentUploadRequest request,
                                            InputStream inputStream, long fileSize, Set<String> callerPermissions) {
        validateTenant(tenantId);
        validateUploadRequest(request);
        requireEditPermission(request.getOwnerType(), callerPermissions);

        byte[] bytes;
        String checksum;
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");

            while ((read = inputStream.read(chunk, 0, chunk.length)) != -1) {
                buffer.write(chunk, 0, read);
                digest.update(chunk, 0, read);
            }
            bytes = buffer.toByteArray();
            checksum = HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new DocumentStorageException("Failed to read document input stream or compute checksum", e);
        }

        long actualSize = fileSize > 0 ? fileSize : bytes.length;
        return uploadBytes(tenantId, request, bytes, actualSize, checksum);
    }

    @Override
    public DocumentResponse uploadDocument(String tenantId, DocumentUploadRequest request, byte[] content,
                                            Set<String> callerPermissions) {
        validateTenant(tenantId);
        validateUploadRequest(request);
        requireEditPermission(request.getOwnerType(), callerPermissions);

        if (content == null) {
            throw new IllegalArgumentException("Document content cannot be null");
        }

        String checksum;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            checksum = HexFormat.of().formatHex(digest.digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new DocumentStorageException("Failed to compute document checksum", e);
        }

        return uploadBytes(tenantId, request, content, content.length, checksum);
    }

    private DocumentResponse uploadBytes(String tenantId, DocumentUploadRequest request, byte[] content,
                                          long fileSize, String checksum) {
        UUID documentId = UUID.randomUUID();
        String storageKey = storageKey(tenantId, request, documentId);

        // 1. Store the physical file first
        storageProvider.store(storageKey, new ByteArrayInputStream(content), fileSize, request.getContentType());

        // 2. Persist metadata with compensation if DB write fails
        DocumentMetadata metadata = metadata(documentId, tenantId, request, storageKey, fileSize, checksum);

        try {
            DocumentMetadata saved = metadataRepository.save(metadata);
            return toResponse(saved);
        } catch (Exception e) {
            log.error("Failed to persist document metadata for key {}. Executing cleanup rollback.", storageKey, e);
            try {
                storageProvider.delete(storageKey);
            } catch (Exception ex) {
                log.warn("Failed to delete storage file during rollback: {}", storageKey, ex);
            }
            throw new DocumentStorageException("Failed to persist document metadata", e);
        }
    }

    // ------------------------------------------------- internal application resume

    static final String APPLICATION_OWNER_TYPE = "APPLICATION";
    static final String APPLICATION_RESUME_LOCK_PREFIX = "document-service:application-resume:";

    /**
     * Stores a resume that ApplicationResumeIntake has ALREADY decoded,
     * structurally checked and malware-scanned outside any transaction — this
     * method only takes the lock, decides new / replay / conflict, and writes.
     *
     * One resume per application, enforced atomically without a schema
     * change: inside this method's transaction a PostgreSQL advisory lock on
     * (tenant, application) is taken BEFORE the existence check and held
     * until commit. The lock is TRIED, never waited for: while another
     * request holds it this one fails at once with 409 UPLOAD_IN_PROGRESS
     * (nothing stored, no pooled connection held waiting). Once the holder
     * has ended, PostgreSQL has already made its commit visible, so the next
     * request's (new) existence query under READ COMMITTED sees the row ->
     * a replay (same bytes) or 409 DOCUMENT_ALREADY_EXISTS; if the holder
     * rolled back, the next request gets the slot. Nothing is written to
     * storage before the check passes.
     *
     * The guarantee covers this endpoint. A staff upload through the JWT API
     * (POST /api/v1/documents) takes no lock; it is unchanged and is not
     * limited to one resume.
     *
     * Failure handling: the file is stored first, then the metadata row is
     * flushed. A flush failure deletes the file at once; a rollback after that
     * deletes it through a transaction synchronization (a commit failure that
     * Spring reports as UNKNOWN keeps it). If the CALLER fails after this
     * returns, the document stays — there is no delete on the internal
     * boundary; a retry of the same bytes recovers its id (replay).
     */
    @Override
    public ApplicationResumeUpload storeApplicationResume(String tenantId, UUID applicationId, ValidatedResume resume,
                                                          String uploadedBy) {
        validateTenant(tenantId);
        if (applicationId == null || resume == null) {
            throw new IllegalArgumentException("Application ID and a validated resume are required");
        }

        String ownerId = applicationId.toString();
        if (!metadataRepository.tryAcquireTransactionLock(APPLICATION_RESUME_LOCK_PREFIX + tenantId + ":" + ownerId)) {
            throw new DocumentUploadInProgressException("A resume upload for this application is already in progress");
        }
        List<DocumentMetadata> existing = metadataRepository
                .findAllByTenantIdAndOwnerTypeIgnoreCaseAndOwnerIdAndDocumentType(
                        tenantId, APPLICATION_OWNER_TYPE, ownerId, DocumentType.RESUME);
        if (!existing.isEmpty()) {
            // Replay (F3): the same bytes for the same tenant + application + RESUME
            // are a retry whose response was lost — hand back the original id and
            // write nothing. Anything else (other bytes, or an old row without a
            // checksum) is a conflicting second resume: 409, and no id is revealed.
            return existing.stream()
                    .filter(document -> sameChecksum(document.getChecksum(), resume.sha256()))
                    .findFirst()
                    .map(document -> new ApplicationResumeUpload(document.getId(), true))
                    .orElseThrow(() -> new DuplicateDocumentException("This application already has a resume"));
        }

        DocumentUploadRequest request = new DocumentUploadRequest(
                APPLICATION_OWNER_TYPE, ownerId, DocumentType.RESUME, resume.filename(), resume.mediaType());
        request.setUploadedBy(uploadedBy);

        UUID documentId = UUID.randomUUID();
        String storageKey = storageKey(tenantId, request, documentId);
        byte[] content = resume.content();

        storageProvider.store(storageKey, new ByteArrayInputStream(content), content.length, resume.mediaType());
        deleteStoredFileOnRollback(storageKey);

        try {
            DocumentMetadata saved = metadataRepository.saveAndFlush(
                    metadata(documentId, tenantId, request, storageKey, content.length, resume.sha256()));
            return new ApplicationResumeUpload(saved.getId(), false);
        } catch (Exception e) {
            log.error("Failed to persist resume metadata for key {}. Deleting the stored file.", storageKey, e);
            deleteQuietly(storageKey);
            throw new DocumentStorageException("Failed to persist document metadata", e);
        }
    }

    private static boolean sameChecksum(String stored, String computed) {
        return stored != null && computed != null
                && MessageDigest.isEqual(stored.getBytes(StandardCharsets.US_ASCII),
                computed.getBytes(StandardCharsets.US_ASCII));
    }

    private void deleteStoredFileOnRollback(String storageKey) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    deleteQuietly(storageKey);
                }
            }
        });
    }

    private void deleteQuietly(String storageKey) {
        try {
            storageProvider.delete(storageKey);
        } catch (Exception ex) {
            log.warn("Failed to delete storage file during rollback: {}", storageKey, ex);
        }
    }

    // ------------------------------------------------------------------ shared

    private String storageKey(String tenantId, DocumentUploadRequest request, UUID documentId) {
        return String.format(
                "tenants/%s/%ss/%s/documents/%s%s",
                tenantId,
                request.getOwnerType().toLowerCase(),
                request.getOwnerId(),
                documentId,
                extractExtension(request.getOriginalFilename())
        );
    }

    private static DocumentMetadata metadata(UUID documentId, String tenantId, DocumentUploadRequest request,
                                             String storageKey, long fileSize, String checksum) {
        DocumentMetadata metadata = new DocumentMetadata();
        metadata.setId(documentId);
        metadata.setTenantId(tenantId);
        metadata.setOwnerType(request.getOwnerType());
        metadata.setOwnerId(request.getOwnerId());
        metadata.setDocumentType(request.getDocumentType());
        metadata.setOriginalFilename(request.getOriginalFilename());
        metadata.setStorageKey(storageKey);
        metadata.setContentType(request.getContentType());
        metadata.setFileSize(fileSize);
        metadata.setChecksum(checksum);
        metadata.setUploadedBy(request.getUploadedBy());
        return metadata;
    }

    @Override
    @Transactional(readOnly = true)
    public DocumentDownloadResponse downloadDocument(String tenantId, UUID documentId, Set<String> callerPermissions) {
        validateTenant(tenantId);

        // Tenant scoping happens first and alone: a document outside the
        // caller's tenant, and a document that simply doesn't exist, must be
        // indistinguishable (404) — see requireViewPermission's Javadoc for
        // why the ownerType permission check only happens after this.
        DocumentMetadata metadata = metadataRepository
                .findByIdAndTenantId(documentId, tenantId)
                .orElseThrow(() -> new DocumentNotFoundException("Document not found: " + documentId));
        requireViewPermission(metadata.getOwnerType(), callerPermissions);

        InputStream stream = storageProvider.load(metadata.getStorageKey());
        return new DocumentDownloadResponse(metadata, stream);
    }

    @Override
    @Transactional(readOnly = true)
    public DocumentResponse getDocumentMetadata(String tenantId, UUID documentId, Set<String> callerPermissions) {
        validateTenant(tenantId);

        DocumentMetadata metadata = metadataRepository
                .findByIdAndTenantId(documentId, tenantId)
                .orElseThrow(() -> new DocumentNotFoundException("Document not found: " + documentId));
        requireViewPermission(metadata.getOwnerType(), callerPermissions);

        return toResponse(metadata);
    }

    @Override
    @Transactional(readOnly = true)
    public List<DocumentResponse> getDocumentsByOwner(String tenantId, String ownerType, String ownerId,
                                                        Set<String> callerPermissions) {
        validateTenant(tenantId);
        requireViewPermission(ownerType, callerPermissions);

        return metadataRepository
                .findAllByTenantIdAndOwnerTypeAndOwnerId(tenantId, ownerType, ownerId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Override
    public void deleteDocument(String tenantId, UUID documentId, Set<String> callerPermissions) {
        validateTenant(tenantId);

        DocumentMetadata metadata = metadataRepository
                .findByIdAndTenantId(documentId, tenantId)
                .orElseThrow(() -> new DocumentNotFoundException("Document not found: " + documentId));
        requireEditPermission(metadata.getOwnerType(), callerPermissions);

        metadataRepository.delete(metadata);
        try {
            storageProvider.delete(metadata.getStorageKey());
        } catch (Exception e) {
            log.warn("Storage file deletion failed for key: {}", metadata.getStorageKey(), e);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean validateDocumentBelongsToTenant(String tenantId, UUID documentId) {
        if (tenantId == null || tenantId.isBlank() || documentId == null) {
            return false;
        }
        return metadataRepository.existsByIdAndTenantId(documentId, tenantId);
    }

    /**
     * ownerType identifies ownership/reference only — it is never itself
     * authorization (see {@link DocumentOwnerAuthorization}). Call this only
     * AFTER a tenant-scoped lookup has already confirmed the document exists
     * for this tenant, so that "wrong permission" and "doesn't exist /
     * belongs to another tenant" both surface distinctly (403 vs 404) —
     * without ever revealing existence across tenants, since the tenant
     * check always runs first and alone.
     */
    private void requireViewPermission(String ownerType, Set<String> callerPermissions) {
        if (!DocumentOwnerAuthorization.canView(ownerType, callerPermissions)) {
            throw new DocumentAccessDeniedException(
                    "Caller does not have permission to view documents owned by " + ownerType);
        }
    }

    private void requireEditPermission(String ownerType, Set<String> callerPermissions) {
        if (!DocumentOwnerAuthorization.canEdit(ownerType, callerPermissions)) {
            throw new DocumentAccessDeniedException(
                    "Caller does not have permission to modify documents owned by " + ownerType);
        }
    }

    private void validateTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("Tenant ID is required");
        }
    }

    private void validateUploadRequest(DocumentUploadRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Upload request cannot be null");
        }
        if (request.getOwnerType() == null || request.getOwnerType().isBlank()) {
            throw new IllegalArgumentException("Owner type is required");
        }
        if (request.getOwnerId() == null || request.getOwnerId().isBlank()) {
            throw new IllegalArgumentException("Owner ID is required");
        }
        if (request.getDocumentType() == null) {
            throw new IllegalArgumentException("Document type is required");
        }
        if (request.getOriginalFilename() == null || request.getOriginalFilename().isBlank()) {
            throw new IllegalArgumentException("Original filename is required");
        }
        if (request.getContentType() == null || request.getContentType().isBlank()) {
            request.setContentType("application/octet-stream");
        }
    }

    private String extractExtension(String filename) {
        if (filename == null) {
            return ".bin";
        }
        int lastDot = filename.lastIndexOf('.');
        if (lastDot > 0 && lastDot < filename.length() - 1) {
            String ext = filename.substring(lastDot).toLowerCase();
            if (ext.matches("^\\.[a-z0-9]{1,10}$")) {
                return ext;
            }
        }
        return ".bin";
    }

    private DocumentResponse toResponse(DocumentMetadata metadata) {
        DocumentResponse response = new DocumentResponse();
        response.setDocumentId(metadata.getId());
        response.setTenantId(metadata.getTenantId());
        response.setOwnerType(metadata.getOwnerType());
        response.setOwnerId(metadata.getOwnerId());
        response.setDocumentType(metadata.getDocumentType());
        response.setOriginalFilename(metadata.getOriginalFilename());
        response.setContentType(metadata.getContentType());
        response.setFileSize(metadata.getFileSize());
        response.setChecksum(metadata.getChecksum());
        response.setUploadedBy(metadata.getUploadedBy());
        response.setCreatedAt(metadata.getCreatedAt());
        return response;
    }
}
