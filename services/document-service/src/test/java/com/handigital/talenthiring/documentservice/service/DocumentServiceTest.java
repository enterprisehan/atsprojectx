package com.handigital.talenthiring.documentservice.service;

import com.handigital.talenthiring.documentservice.dto.DocumentDownloadResponse;
import com.handigital.talenthiring.documentservice.dto.DocumentResponse;
import com.handigital.talenthiring.documentservice.dto.DocumentUploadRequest;
import com.handigital.talenthiring.documentservice.exception.DocumentAccessDeniedException;
import com.handigital.talenthiring.documentservice.exception.DocumentNotFoundException;
import com.handigital.talenthiring.documentservice.exception.DocumentStorageException;
import com.handigital.talenthiring.documentservice.model.DocumentMetadata;
import com.handigital.talenthiring.documentservice.model.DocumentType;
import com.handigital.talenthiring.documentservice.repository.DocumentMetadataRepository;
import com.handigital.talenthiring.documentservice.storage.DocumentStorageProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Ported verbatim from application-service's own {@code DocumentServiceTest}
 * — same behavior, same assertions, package renamed only.
 */
@ExtendWith(MockitoExtension.class)
class DocumentServiceTest {

    @Mock
    private DocumentMetadataRepository metadataRepository;

    @Mock
    private DocumentStorageProvider storageProvider;

    private DocumentServiceImpl documentService;

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

    @Mock
    private com.handigital.talenthiring.documentservice.scanner.ResumeScanner scanner;

    /** The internal resume path: the real intake (decode, checks, scan) over the real store. */
    private ApplicationResumeIntake intake;

    @BeforeEach
    void setUp() {
        documentService = new DocumentServiceImpl(metadataRepository, storageProvider);
        intake = new ApplicationResumeIntake(documentService, scanner);
        lenient().when(scanner.scan(any())).thenReturn(
                com.handigital.talenthiring.documentservice.scanner.ResumeScanner.Verdict.clean());
    }

    @Test
    void uploadDocument_supportsGenericDocumentTypes() {
        for (DocumentType type : List.of(
                DocumentType.RESUME,
                DocumentType.KYC_DOCUMENT,
                DocumentType.EDUCATION_CERTIFICATE,
                DocumentType.OFFER_LETTER,
                DocumentType.OTHER
        )) {
            DocumentUploadRequest request = new DocumentUploadRequest(
                    "APPLICATION",
                    "app-101",
                    type,
                    "doc-" + type.name().toLowerCase() + ".pdf",
                    "application/pdf"
            );
            byte[] content = ("Sample content for " + type.name()).getBytes(StandardCharsets.UTF_8);

            when(metadataRepository.save(any(DocumentMetadata.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            DocumentResponse response = documentService.uploadDocument(TENANT_A, request, content, Set.of("candidate.edit"));

            assertNotNull(response);
            assertNotNull(response.getDocumentId());
            assertEquals(TENANT_A, response.getTenantId());
            assertEquals(type, response.getDocumentType());
            assertEquals(request.getOriginalFilename(), response.getOriginalFilename());
            assertEquals(content.length, response.getFileSize());
            assertNotNull(response.getChecksum());

            ArgumentCaptor<String> storageKeyCaptor = ArgumentCaptor.forClass(String.class);
            verify(storageProvider, atLeastOnce()).store(
                    storageKeyCaptor.capture(),
                    any(InputStream.class),
                    eq((long) content.length),
                    eq("application/pdf")
            );

            String storageKey = storageKeyCaptor.getValue();
            assertTrue(storageKey.startsWith("tenants/" + TENANT_A + "/applications/app-101/documents/"));
            assertTrue(storageKey.endsWith(".pdf"));
            assertFalse(storageKey.contains(request.getOriginalFilename()),
                    "Storage key must not contain original user filename");
        }
    }

    @Test
    void downloadDocument_tenantCannotAccessOtherTenantDocument() {
        UUID docId = UUID.randomUUID();

        when(metadataRepository.findByIdAndTenantId(docId, TENANT_B))
                .thenReturn(Optional.empty());

        assertThrows(DocumentNotFoundException.class, () ->
                documentService.downloadDocument(TENANT_B, docId, Set.of("candidate.view"))
        );

        verify(storageProvider, never()).load(any());
    }

    @Test
    void downloadDocument_tenantCanAccessOwnDocument() {
        UUID docId = UUID.randomUUID();
        DocumentMetadata metadata = new DocumentMetadata();
        metadata.setId(docId);
        metadata.setTenantId(TENANT_A);
        metadata.setOwnerType("APPLICATION");
        metadata.setStorageKey("tenants/tenant-a/applications/app-1/documents/" + docId + ".pdf");
        metadata.setContentType("application/pdf");
        metadata.setOriginalFilename("resume.pdf");
        metadata.setFileSize(100L);

        when(metadataRepository.findByIdAndTenantId(docId, TENANT_A))
                .thenReturn(Optional.of(metadata));
        when(storageProvider.load(metadata.getStorageKey()))
                .thenReturn(new ByteArrayInputStream("test content".getBytes(StandardCharsets.UTF_8)));

        DocumentDownloadResponse response = documentService.downloadDocument(TENANT_A, docId, Set.of("candidate.view"));

        assertNotNull(response);
        assertEquals("resume.pdf", response.getOriginalFilename());
        assertEquals("application/pdf", response.getContentType());
        assertNotNull(response.getInputStream());
    }

    @Test
    void validateDocumentBelongsToTenant_returnsFalseForDifferentTenant() {
        UUID docId = UUID.randomUUID();
        when(metadataRepository.existsByIdAndTenantId(docId, TENANT_B))
                .thenReturn(false);

        assertFalse(documentService.validateDocumentBelongsToTenant(TENANT_B, docId));
    }

    @Test
    void validateDocumentBelongsToTenant_returnsTrueForCorrectTenant() {
        UUID docId = UUID.randomUUID();
        when(metadataRepository.existsByIdAndTenantId(docId, TENANT_A))
                .thenReturn(true);

        assertTrue(documentService.validateDocumentBelongsToTenant(TENANT_A, docId));
    }

    @Test
    void uploadDocument_whenMetadataPersistenceFails_compensatesByDeletingStoredFile() {
        DocumentUploadRequest request = new DocumentUploadRequest(
                "APPLICATION",
                "app-101",
                DocumentType.RESUME,
                "resume.pdf",
                "application/pdf"
        );
        byte[] content = "resume bytes".getBytes(StandardCharsets.UTF_8);

        when(metadataRepository.save(any(DocumentMetadata.class)))
                .thenThrow(new RuntimeException("Database error saving metadata"));

        assertThrows(DocumentStorageException.class, () ->
                documentService.uploadDocument(TENANT_A, request, content, Set.of("candidate.edit"))
        );

        ArgumentCaptor<String> deletedKeyCaptor = ArgumentCaptor.forClass(String.class);
        verify(storageProvider).delete(deletedKeyCaptor.capture());

        assertTrue(deletedKeyCaptor.getValue().startsWith("tenants/" + TENANT_A + "/applications/app-101/documents/"));
    }

    @Test
    void deleteDocument_removesMetadataAndStorageFile() {
        UUID docId = UUID.randomUUID();
        DocumentMetadata metadata = new DocumentMetadata();
        metadata.setId(docId);
        metadata.setTenantId(TENANT_A);
        metadata.setOwnerType("APPLICATION");
        metadata.setStorageKey("tenants/tenant-a/applications/app-1/documents/" + docId + ".pdf");

        when(metadataRepository.findByIdAndTenantId(docId, TENANT_A))
                .thenReturn(Optional.of(metadata));

        documentService.deleteDocument(TENANT_A, docId, Set.of("candidate.edit"));

        verify(metadataRepository).delete(metadata);
        verify(storageProvider).delete(metadata.getStorageKey());
    }

    // ------------------------------------------------------- ownerType authorization

    @Test
    void uploadDocument_callerLacksRequiredPermissionForOwnerType_isDeniedBeforeTouchingStorage() {
        DocumentUploadRequest request = new DocumentUploadRequest(
                "APPLICATION", "app-101", DocumentType.RESUME, "resume.pdf", "application/pdf");
        byte[] content = "resume bytes".getBytes(StandardCharsets.UTF_8);

        assertThrows(DocumentAccessDeniedException.class, () ->
                documentService.uploadDocument(TENANT_A, request, content, Set.of("candidate.view"))
        );

        verify(storageProvider, never()).store(any(), any(), anyLong(), any());
        verify(metadataRepository, never()).save(any());
    }

    @Test
    void downloadDocument_callerLacksViewPermissionForDocumentsActualOwnerType_isDeniedEvenThoughTenantMatches() {
        UUID docId = UUID.randomUUID();
        DocumentMetadata metadata = new DocumentMetadata();
        metadata.setId(docId);
        metadata.setTenantId(TENANT_A);
        metadata.setOwnerType("OFFER");
        metadata.setStorageKey("tenants/tenant-a/offers/offer-1/documents/" + docId + ".pdf");

        when(metadataRepository.findByIdAndTenantId(docId, TENANT_A))
                .thenReturn(Optional.of(metadata));

        // Caller has candidate.view (would be enough for a CANDIDATE/APPLICATION
        // document) but the document here is OFFER-owned, which requires offer.view.
        assertThrows(DocumentAccessDeniedException.class, () ->
                documentService.downloadDocument(TENANT_A, docId, Set.of("candidate.view"))
        );

        verify(storageProvider, never()).load(any());
    }

    @Test
    void deleteDocument_callerLacksEditPermissionForDocumentsActualOwnerType_isDenied() {
        UUID docId = UUID.randomUUID();
        DocumentMetadata metadata = new DocumentMetadata();
        metadata.setId(docId);
        metadata.setTenantId(TENANT_A);
        metadata.setOwnerType("JOB");
        metadata.setStorageKey("tenants/tenant-a/jobs/job-1/documents/" + docId + ".pdf");

        when(metadataRepository.findByIdAndTenantId(docId, TENANT_A))
                .thenReturn(Optional.of(metadata));

        assertThrows(DocumentAccessDeniedException.class, () ->
                documentService.deleteDocument(TENANT_A, docId, Set.of("candidate.edit"))
        );

        verify(metadataRepository, never()).delete(any());
        verify(storageProvider, never()).delete(any());
    }

    @Test
    void uploadDocument_supportsDifferentOwnerTypesWithTheSameGenericModel() {
        record Case(String ownerType, String ownerId, String editPermission) {
        }

        List<Case> cases = List.of(
                new Case("CANDIDATE", "C123", "candidate.edit"),
                new Case("JOB", "J456", "job.manage"),
                new Case("APPLICATION", "A789", "candidate.edit"),
                new Case("OFFER", "O321", "offer.manage")
        );

        for (Case testCase : cases) {
            DocumentUploadRequest request = new DocumentUploadRequest(
                    testCase.ownerType(), testCase.ownerId(), DocumentType.OTHER, "doc.pdf", "application/pdf");
            byte[] content = ("content for " + testCase.ownerType()).getBytes(StandardCharsets.UTF_8);

            when(metadataRepository.save(any(DocumentMetadata.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            DocumentResponse response = documentService.uploadDocument(
                    TENANT_A, request, content, Set.of(testCase.editPermission()));

            assertEquals(testCase.ownerType(), response.getOwnerType());
            assertEquals(testCase.ownerId(), response.getOwnerId());
        }
    }

    // -------------------------------------------------------------- integrity

    @Test
    void uploadDocument_checksumIsTheActualSha256OfTheBytes_notJustNonNull() throws Exception {
        DocumentUploadRequest request = new DocumentUploadRequest(
                "APPLICATION", "app-101", DocumentType.RESUME, "resume.pdf", "application/pdf");
        byte[] content = "exact bytes to hash".getBytes(StandardCharsets.UTF_8);

        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        String expectedChecksum = HexFormat.of().formatHex(digest.digest(content));

        when(metadataRepository.save(any(DocumentMetadata.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        DocumentResponse response = documentService.uploadDocument(TENANT_A, request, content, Set.of("candidate.edit"));

        assertEquals(expectedChecksum, response.getChecksum());
    }

    @Test
    void documentMetadata_hasNoByteArrayOrLobField_bytesAreNeverPersistedInTheEntity() {
        for (Field field : DocumentMetadata.class.getDeclaredFields()) {
            assertNotEquals(byte[].class, field.getType(),
                    "DocumentMetadata must not have a byte[] field (found: " + field.getName() + ")");
            assertFalse(field.isAnnotationPresent(jakarta.persistence.Lob.class),
                    "DocumentMetadata must not have an @Lob field (found: " + field.getName() + ")");
        }
    }

    // ------------------------------------------------------- storage-failure safety

    @Test
    void uploadDocument_whenStorageWriteFails_neverPersistsMetadata() {
        DocumentUploadRequest request = new DocumentUploadRequest(
                "APPLICATION", "app-101", DocumentType.RESUME, "resume.pdf", "application/pdf");
        byte[] content = "resume bytes".getBytes(StandardCharsets.UTF_8);

        doThrow(new DocumentStorageException("disk full"))
                .when(storageProvider).store(any(), any(), anyLong(), any());

        assertThrows(DocumentStorageException.class, () ->
                documentService.uploadDocument(TENANT_A, request, content, Set.of("candidate.edit"))
        );

        // No misleading metadata row for bytes that were never actually written.
        verify(metadataRepository, never()).save(any());
    }

    // ------------------------------------------- internal application resume

    private static final UUID APP_ID = UUID.fromString("3f2504e0-4f89-11d3-9a0c-0305e82c3301");

    @Test
    void applicationResume_isScannedBeforeAnyLockOrStorage() {
        lockAvailable();
        when(metadataRepository.saveAndFlush(any(DocumentMetadata.class))).thenAnswer(inv -> inv.getArgument(0));

        intake.upload(TENANT_A, APP_ID, "cv.pdf", pdfBase64(), "service:x");

        org.mockito.InOrder order = inOrder(scanner, metadataRepository, storageProvider);
        order.verify(scanner).scan(any());
        order.verify(metadataRepository).tryAcquireTransactionLock(any());
        order.verify(storageProvider).store(any(), any(), anyLong(), any());
    }

    @Test
    void applicationResume_infected_isRejectedWithoutLockOrStorage() {
        when(scanner.scan(any())).thenReturn(
                com.handigital.talenthiring.documentservice.scanner.ResumeScanner.Verdict.infected("Test.Sig"));

        com.handigital.talenthiring.documentservice.exception.MalwareDetectedException thrown = assertThrows(
                com.handigital.talenthiring.documentservice.exception.MalwareDetectedException.class,
                () -> intake.upload(TENANT_A, APP_ID, "cv.pdf", pdfBase64(), "service:x"));

        assertEquals("Test.Sig", thrown.signature());
        assertFalse(thrown.getMessage().contains("Test.Sig"), "the signature must not reach the caller");
        verifyNoInteractions(metadataRepository, storageProvider);
    }

    @Test
    void applicationResume_scannerUnavailable_failsClosedWithoutLockOrStorage() {
        when(scanner.scan(any())).thenThrow(
                new com.handigital.talenthiring.documentservice.exception.ScanUnavailableException("down"));

        assertThrows(com.handigital.talenthiring.documentservice.exception.ScanUnavailableException.class,
                () -> intake.upload(TENANT_A, APP_ID, "cv.pdf", pdfBase64(), "service:x"));

        verifyNoInteractions(metadataRepository, storageProvider);
    }

    @Test
    void applicationResume_invalidFilesAreNeverSentToTheScanner() {
        String text = com.handigital.talenthiring.documentservice.testsupport.ResumeSamples.base64(
                com.handigital.talenthiring.documentservice.testsupport.ResumeSamples.text());

        assertThrows(com.handigital.talenthiring.documentservice.exception.UnsupportedDocumentContentException.class,
                () -> intake.upload(TENANT_A, APP_ID, "cv.pdf", text, "service:x"));

        verifyNoInteractions(scanner);
    }

    private void lockAvailable() {
        when(metadataRepository.tryAcquireTransactionLock(
                "document-service:application-resume:" + TENANT_A + ":" + APP_ID)).thenReturn(true);
    }

    @Test
    void applicationResume_lockHeldByAnotherRequest_failsAtOnceAsInProgress_withoutCheckingOrStoring() {
        when(metadataRepository.tryAcquireTransactionLock(any())).thenReturn(false);

        assertThrows(com.handigital.talenthiring.documentservice.exception.DocumentUploadInProgressException.class, () ->
                intake.upload(TENANT_A, APP_ID, "cv.pdf", pdfBase64(), "service:x"));

        verify(metadataRepository, never()).findAllByTenantIdAndOwnerTypeIgnoreCaseAndOwnerIdAndDocumentType(
                any(), any(), any(), any());
        verifyNoInteractions(storageProvider);
        verify(metadataRepository, never()).saveAndFlush(any());
    }

    private static String pdfBase64() {
        return com.handigital.talenthiring.documentservice.testsupport.ResumeSamples.base64(
                com.handigital.talenthiring.documentservice.testsupport.ResumeSamples.pdf("unit"));
    }

    @Test
    void applicationResume_locksBeforeCheckingAndChecksBeforeStoring_andFixesOwnerAndType() {
        lockAvailable();
        when(metadataRepository.saveAndFlush(any(DocumentMetadata.class))).thenAnswer(inv -> inv.getArgument(0));

        ApplicationResumeUpload result = intake.upload(
                TENANT_A, APP_ID, "cv.pdf", pdfBase64(), "service:application-service");

        org.mockito.InOrder order = inOrder(metadataRepository, storageProvider);
        order.verify(metadataRepository).tryAcquireTransactionLock(
                "document-service:application-resume:" + TENANT_A + ":" + APP_ID);
        order.verify(metadataRepository).findAllByTenantIdAndOwnerTypeIgnoreCaseAndOwnerIdAndDocumentType(
                TENANT_A, "APPLICATION", APP_ID.toString(), DocumentType.RESUME);
        order.verify(storageProvider).store(any(), any(), anyLong(), eq("application/pdf"));
        ArgumentCaptor<DocumentMetadata> saved = ArgumentCaptor.forClass(DocumentMetadata.class);
        order.verify(metadataRepository).saveAndFlush(saved.capture());

        assertFalse(result.replayed());
        assertEquals(saved.getValue().getId(), result.documentId());
        assertEquals(TENANT_A, saved.getValue().getTenantId());
        assertEquals("APPLICATION", saved.getValue().getOwnerType());
        assertEquals(APP_ID.toString(), saved.getValue().getOwnerId());
        assertEquals(DocumentType.RESUME, saved.getValue().getDocumentType());
        assertEquals("application/pdf", saved.getValue().getContentType());
        assertEquals("cv.pdf", saved.getValue().getOriginalFilename());
        assertEquals("service:application-service", saved.getValue().getUploadedBy());
        assertEquals(PDF_SHA256, saved.getValue().getChecksum());
    }

    @Test
    void applicationResume_existingResumeWithOtherContent_isConflict_andNothingIsStored() {
        lockAvailable();
        existingResumes(existingResume("0".repeat(64)));

        assertThrows(com.handigital.talenthiring.documentservice.exception.DuplicateDocumentException.class, () ->
                intake.upload(TENANT_A, APP_ID, "cv.pdf", pdfBase64(), "service:x"));

        verifyNoInteractions(storageProvider);
        verify(metadataRepository, never()).saveAndFlush(any());
    }

    @Test
    void applicationResume_existingResumeWithoutChecksum_isConflict_neverAReplay() {
        lockAvailable();
        existingResumes(existingResume(null));

        assertThrows(com.handigital.talenthiring.documentservice.exception.DuplicateDocumentException.class, () ->
                intake.upload(TENANT_A, APP_ID, "cv.pdf", pdfBase64(), "service:x"));

        verifyNoInteractions(storageProvider);
    }

    @Test
    void applicationResume_sameContentAgain_isAReplayOfTheOriginal_andWritesNothing() {
        lockAvailable();
        DocumentMetadata original = existingResume(PDF_SHA256);
        existingResumes(existingResume("f".repeat(64)), original);

        ApplicationResumeUpload result = intake.upload(
                TENANT_A, APP_ID, "renamed.pdf", pdfBase64(), "service:x");

        assertTrue(result.replayed());
        assertEquals(original.getId(), result.documentId());
        verifyNoInteractions(storageProvider);
        verify(metadataRepository, never()).saveAndFlush(any());
        verify(metadataRepository, never()).save(any());
    }

    private static final String PDF_SHA256 = sha256(
            com.handigital.talenthiring.documentservice.testsupport.ResumeSamples.pdf("unit"));

    private void existingResumes(DocumentMetadata... rows) {
        when(metadataRepository.findAllByTenantIdAndOwnerTypeIgnoreCaseAndOwnerIdAndDocumentType(
                TENANT_A, "APPLICATION", APP_ID.toString(), DocumentType.RESUME)).thenReturn(List.of(rows));
    }

    private static DocumentMetadata existingResume(String checksum) {
        DocumentMetadata row = new DocumentMetadata();
        row.setId(UUID.randomUUID());
        row.setTenantId(TENANT_A);
        row.setOwnerType("APPLICATION");
        row.setOwnerId(APP_ID.toString());
        row.setDocumentType(DocumentType.RESUME);
        row.setChecksum(checksum);
        return row;
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void applicationResume_invalidContent_isRejectedBeforeLockingOrStoring() {
        String text = com.handigital.talenthiring.documentservice.testsupport.ResumeSamples.base64(
                com.handigital.talenthiring.documentservice.testsupport.ResumeSamples.text());

        assertThrows(com.handigital.talenthiring.documentservice.exception.UnsupportedDocumentContentException.class, () ->
                intake.upload(TENANT_A, APP_ID, "cv.pdf", text, "service:x"));
        assertThrows(com.handigital.talenthiring.documentservice.exception.UnsupportedDocumentContentException.class, () ->
                intake.upload(TENANT_A, APP_ID, "cv.docx", pdfBase64(), "service:x"));
        assertThrows(IllegalArgumentException.class, () ->
                intake.upload(TENANT_A, APP_ID, "cv.pdf", "%%%not-base64", "service:x"));
        assertThrows(com.handigital.talenthiring.documentservice.exception.DocumentTooLargeException.class, () ->
                intake.upload(TENANT_A, APP_ID, "cv.pdf",
                        "A".repeat(ApplicationResumeIntake.MAX_APPLICATION_RESUME_BASE64_LENGTH + 4), "service:x"));

        verify(metadataRepository, never()).tryAcquireTransactionLock(any());
        verifyNoInteractions(storageProvider);
    }

    @Test
    void applicationResume_decodedSizeLimitIsTheExisting10Mb() {
        assertEquals(10 * 1024 * 1024, ApplicationResumeIntake.MAX_APPLICATION_RESUME_BYTES);
        assertEquals(13_981_016, ApplicationResumeIntake.MAX_APPLICATION_RESUME_BASE64_LENGTH);
    }

    @Test
    void applicationResume_metadataFlushFails_deletesTheStoredFile() {
        lockAvailable();
        when(metadataRepository.saveAndFlush(any(DocumentMetadata.class)))
                .thenThrow(new RuntimeException("constraint violation"));

        assertThrows(DocumentStorageException.class, () ->
                intake.upload(TENANT_A, APP_ID, "cv.pdf", pdfBase64(), "service:x"));

        ArgumentCaptor<String> stored = ArgumentCaptor.forClass(String.class);
        verify(storageProvider).store(stored.capture(), any(), anyLong(), any());
        verify(storageProvider).delete(stored.getValue());
        assertTrue(stored.getValue().startsWith("tenants/" + TENANT_A + "/applications/" + APP_ID + "/documents/"));
    }

    @Test
    void applicationResume_storageWriteFails_neverWritesMetadata() {
        lockAvailable();
        doThrow(new DocumentStorageException("disk full")).when(storageProvider).store(any(), any(), anyLong(), any());

        assertThrows(DocumentStorageException.class, () ->
                intake.upload(TENANT_A, APP_ID, "cv.pdf", pdfBase64(), "service:x"));

        verify(metadataRepository, never()).saveAndFlush(any());
    }

    @Test
    void jwtUploadPath_takesNoLock_andIsUnchanged() {
        when(metadataRepository.save(any(DocumentMetadata.class))).thenAnswer(inv -> inv.getArgument(0));
        DocumentUploadRequest request = new DocumentUploadRequest(
                "APPLICATION", APP_ID.toString(), DocumentType.RESUME, "resume.txt", "text/plain");

        documentService.uploadDocument(TENANT_A, request, "text".getBytes(StandardCharsets.UTF_8), Set.of("candidate.edit"));

        verify(metadataRepository, never()).tryAcquireTransactionLock(any());
        verify(metadataRepository).save(any(DocumentMetadata.class));
        verify(metadataRepository, never()).saveAndFlush(any());
    }
}
