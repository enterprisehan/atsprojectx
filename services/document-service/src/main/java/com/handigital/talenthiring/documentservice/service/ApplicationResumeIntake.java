package com.handigital.talenthiring.documentservice.service;

import com.handigital.talenthiring.documentservice.exception.DocumentStorageException;
import com.handigital.talenthiring.documentservice.exception.DocumentTooLargeException;
import com.handigital.talenthiring.documentservice.exception.MalwareDetectedException;
import com.handigital.talenthiring.documentservice.exception.UnsupportedDocumentContentException;
import com.handigital.talenthiring.documentservice.scanner.ResumeScanner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

/**
 * The internal resume upload, in order, deliberately NOT transactional: the
 * cheap and the slow checks all happen before a database connection, lock or
 * storage write is taken —
 *
 *   1. size: the Base64 length is checked before decoding; 10 MB decoded;
 *   2. structure: PDF or DOCX only, no active content (ResumeFileType);
 *   3. name: the client's filename must match the detected type;
 *   4. checksum: SHA-256, for one-resume / replay decisions;
 *   5. malware scan (ClamAV) — fail closed: no verdict, no upload (503);
 *      infected, 422 and nothing stored;
 *
 * and only then DocumentService#storeApplicationResume (transactional: lock,
 * new / replay / conflict, write). A retry of the same bytes is scanned again
 * and then recognised as a replay. Never logs content or filenames.
 */
@Service
public class ApplicationResumeIntake {

    private static final Logger log = LoggerFactory.getLogger(ApplicationResumeIntake.class);

    /** Largest decoded resume: the 10 MB limit application-service and candidate-service already enforce. */
    static final int MAX_APPLICATION_RESUME_BYTES = 10 * 1024 * 1024;

    /** Base64 length of {@link #MAX_APPLICATION_RESUME_BYTES}; checked BEFORE decoding. */
    static final int MAX_APPLICATION_RESUME_BASE64_LENGTH = ((MAX_APPLICATION_RESUME_BYTES + 2) / 3) * 4;

    private final DocumentService documentService;
    private final ResumeScanner scanner;

    public ApplicationResumeIntake(DocumentService documentService, ResumeScanner scanner) {
        this.documentService = documentService;
        this.scanner = scanner;
    }

    public ApplicationResumeUpload upload(String tenantId, UUID applicationId, String originalFilename,
                                          String base64Data, String uploadedBy) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("Tenant ID is required");
        }
        if (applicationId == null) {
            throw new IllegalArgumentException("Application ID is required");
        }

        byte[] content = decode(base64Data);
        ResumeFileType type = ResumeFileType.detect(content)
                .orElseThrow(() -> new UnsupportedDocumentContentException(
                        "Resume must be a well-formed PDF or DOCX file without active content"));
        String filename = type.safeFilename(originalFilename);
        if (filename == null) {
            throw new UnsupportedDocumentContentException(
                    "The filename's extension does not match the file's content (" + type.extension() + ")");
        }
        String sha256 = sha256(content);

        ResumeScanner.Verdict verdict = scanner.scan(content);
        if (verdict.infected()) {
            log.warn("Resume rejected by malware scan: tenant={} applicationId={} signature={}",
                    tenantId, applicationId, verdict.signature());
            throw new MalwareDetectedException(verdict.signature());
        }

        return documentService.storeApplicationResume(tenantId, applicationId,
                new ValidatedResume(filename, type.mediaType(), content, sha256), uploadedBy);
    }

    private static byte[] decode(String base64Data) {
        if (base64Data == null || base64Data.isBlank()) {
            throw new IllegalArgumentException("Resume data is empty");
        }
        if (base64Data.length() > MAX_APPLICATION_RESUME_BASE64_LENGTH) {
            throw new DocumentTooLargeException("Resume exceeds maximum allowed size of 10 MB");
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(base64Data);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Resume must be valid Base64-encoded data");
        }
        if (decoded.length == 0) {
            throw new IllegalArgumentException("Resume data is empty");
        }
        if (decoded.length > MAX_APPLICATION_RESUME_BYTES) {
            throw new DocumentTooLargeException("Resume exceeds maximum allowed size of 10 MB");
        }
        return decoded;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new DocumentStorageException("Failed to compute document checksum", e);
        }
    }
}
