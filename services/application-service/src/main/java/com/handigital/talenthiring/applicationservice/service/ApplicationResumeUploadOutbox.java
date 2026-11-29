package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.repository.ApplicationResumeUploadOutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Queues an application's resume for upload to document-service (Phase B,
 * F2). Runs INSIDE the transaction that created the application (MANDATORY):
 * the application and its outbox row commit or roll back together, so the
 * relay — and therefore the service token — only ever sees committed
 * applications. Nothing calls another service here.
 *
 * Tenant and application come from the application row as this transaction
 * sees it, never from the request. One resume per application; the 10 MB
 * limit is enforced before any byte is written. Neither the filename nor the
 * content is ever logged.
 */
@Service
public class ApplicationResumeUploadOutbox {

    private static final Logger log = LoggerFactory.getLogger(ApplicationResumeUploadOutbox.class);

    /** The resume limit application-service, candidate-service and document-service share. */
    public static final int MAX_RESUME_BYTES = 10 * 1024 * 1024;

    private final ApplicationRepository applicationRepository;
    private final ApplicationResumeUploadOutboxRepository outboxRepository;

    public ApplicationResumeUploadOutbox(ApplicationRepository applicationRepository,
                                         ApplicationResumeUploadOutboxRepository outboxRepository) {
        this.applicationRepository = applicationRepository;
        this.outboxRepository = outboxRepository;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(Application application, String originalFilename, byte[] content) {
        if (application == null || application.getId() == null) {
            throw new IllegalArgumentException("A persisted application is required");
        }
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("Resume data is empty");
        }
        if (content.length > MAX_RESUME_BYTES) {
            throw new IllegalArgumentException("Resume exceeds maximum allowed size of 10 MB");
        }

        // Authoritative: the row as this transaction sees it, in its own tenant.
        Application persisted = applicationRepository
                .findByIdAndTenantId(application.getId(), application.getTenantId())
                .orElseThrow(() -> new IllegalStateException(
                        "Application " + application.getId() + " does not exist in its tenant"));
        if (persisted.getResumeDocumentId() != null) {
            throw new IllegalStateException("Application " + persisted.getId() + " already has a resume");
        }

        int queued = outboxRepository.enqueue(UUID.randomUUID(), persisted.getTenantId(), persisted.getId(),
                safeFilename(originalFilename), content, content.length, sha256(content), OffsetDateTime.now());
        if (queued != 1) {
            throw new IllegalStateException("Application " + persisted.getId() + " already has a resume upload queued");
        }
        log.info("Resume upload queued: applicationId={} tenant={} size={}",
                persisted.getId(), persisted.getTenantId(), content.length);
    }

    /** A display name only — document-service re-checks it against the detected type. */
    static String safeFilename(String requested) {
        String name = requested == null ? "" : requested;
        int separator = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        name = name.substring(separator + 1)
                .replaceAll("[\\p{Cntrl}\\p{Cf}\"<>:|?*]", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (name.isBlank()) {
            return "resume";
        }
        return name.length() <= 255 ? name : name.substring(name.length() - 255);
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
