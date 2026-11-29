package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.client.ResumeUploadAttemptResult;
import com.handigital.talenthiring.applicationservice.config.ResumeUploadRelayProperties;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.entity.ApplicationResumeUploadEvent.Status;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.repository.ApplicationResumeUploadOutboxRepository;
import com.handigital.talenthiring.applicationservice.repository.ApplicationResumeUploadOutboxRepository.Claim;
import com.handigital.talenthiring.applicationservice.repository.ApplicationResumeUploadOutboxRepository.Payload;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * The resume upload relay's short transactions (the provisioning outbox's
 * store pattern); the HTTP upload happens between them with no transaction,
 * lock or database connection held.
 *
 * 1. housekeep: expires stale PENDING rows (bytes cleared) and deletes old
 *    DELIVERED rows (no bytes). FAILED rows are kept for operators.
 * 2. claimDue: FOR UPDATE SKIP LOCKED picks due PENDING rows (identifiers
 *    only) and pushes their next_attempt_at out by the claim timeout.
 * 3. prepare: reloads the APPLICATION by (id, tenant) — the authoritative,
 *    committed record — and the row's bytes. A missing or foreign application
 *    is a permanent failure decided here, before any token is minted.
 * 4. record: stores the outcome with guarded statements. On success the
 *    application's resume id is set (only if it has none, or already this
 *    one) and the row is DELIVERED — bytes cleared — in one transaction.
 */
@Service
public class ResumeUploadOutboxStore {

    /** A claimed row: identifiers only. */
    public record ClaimedUpload(UUID id, String tenantId, UUID applicationId, int attempts) {
    }

    /** What to upload, or why not. Never logged (holds the bytes). */
    public record PreparedUpload(Application application, String originalFilename, byte[] content,
                                 String failureCode) {

        static PreparedUpload failure(String code) {
            return new PreparedUpload(null, null, null, code);
        }

        @Override
        public String toString() {
            return "PreparedUpload[failureCode=" + failureCode + ", filename and content redacted]";
        }
    }

    private final ApplicationResumeUploadOutboxRepository outboxRepository;
    private final ApplicationRepository applicationRepository;
    private final ResumeUploadRelayProperties properties;

    public ResumeUploadOutboxStore(ApplicationResumeUploadOutboxRepository outboxRepository,
                                   ApplicationRepository applicationRepository,
                                   ResumeUploadRelayProperties properties) {
        this.outboxRepository = outboxRepository;
        this.applicationRepository = applicationRepository;
        this.properties = properties;
    }

    public record Housekeeping(int expired, int deleted) {
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Housekeeping housekeep(OffsetDateTime now) {
        int expired = outboxRepository.expirePendingCreatedBefore(now.minus(properties.maxPendingAge()), now);
        int deleted = outboxRepository.deleteDeliveredBefore(now.minus(properties.deliveredRetention()));
        return new Housekeeping(expired, deleted);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<ClaimedUpload> claimDue(OffsetDateTime now) {
        List<Claim> due = outboxRepository.lockDuePending(now, properties.batchSize());
        if (due.isEmpty()) {
            return List.of();
        }
        outboxRepository.claimUntil(due.stream().map(Claim::getId).toList(), now.plus(properties.claimTimeout()), now);
        return due.stream()
                .map(claim -> new ClaimedUpload(claim.getId(), claim.getTenantId(), claim.getApplicationId(),
                        claim.getAttempts()))
                .toList();
    }

    /** @return what to upload, a failure decided before any upload, or null if the row is no longer PENDING */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public PreparedUpload prepare(ClaimedUpload claim) {
        Payload payload = outboxRepository.findPendingPayload(claim.id()).orElse(null);
        if (payload == null) {
            return null;
        }
        Application application = applicationRepository
                .findByIdAndTenantId(claim.applicationId(), claim.tenantId())
                .orElse(null);
        if (application == null) {
            return PreparedUpload.failure("APPLICATION_NOT_FOUND");
        }
        byte[] content = payload.getContent();
        if (content == null || !ApplicationResumeUploadOutbox.sha256(content).equals(payload.getContentSha256())) {
            return PreparedUpload.failure("CONTENT_CHECKSUM_MISMATCH");
        }
        return new PreparedUpload(application, payload.getOriginalFilename(), content, null);
    }

    /** @return the status the row ended in, or null if it was no longer PENDING */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Status record(ClaimedUpload claim, ResumeUploadAttemptResult result, OffsetDateTime now) {
        int changed;
        Status status;
        switch (result.kind()) {
            case DELIVERED -> {
                int attached = applicationRepository.attachUploadedResume(
                        claim.applicationId(), claim.tenantId(), result.documentId(), now);
                if (attached == 1) {
                    changed = outboxRepository.markDelivered(claim.id(), result.documentId(), now);
                    status = Status.DELIVERED;
                } else {
                    // Gone, moved tenant, or already holds a different resume: never overwrite.
                    changed = outboxRepository.markFailed(claim.id(), "APPLICATION_RESUME_CONFLICT", 1, now);
                    status = Status.FAILED;
                }
            }
            case PERMANENT -> {
                changed = outboxRepository.markFailed(claim.id(), code(result.errorCode()), 1, now);
                status = Status.FAILED;
            }
            case RETRY -> {
                int attemptsMade = claim.attempts() + 1;
                if (attemptsMade >= properties.maxAttempts()) {
                    changed = outboxRepository.markFailed(claim.id(), code("RETRY_EXHAUSTED_" + result.errorCode()), 1, now);
                    status = Status.FAILED;
                } else {
                    changed = outboxRepository.scheduleRetry(claim.id(), code(result.errorCode()),
                            now.plus(properties.backoffAfter(attemptsMade)), now);
                    status = Status.PENDING;
                }
            }
            default -> throw new IllegalStateException("Unknown result " + result.kind());
        }
        return changed == 1 ? status : null;
    }

    /** Fixed-text codes only; bounded to the column (last_error_code VARCHAR(80)). */
    private static String code(String errorCode) {
        String value = errorCode == null || errorCode.isBlank() ? "UNKNOWN" : errorCode;
        return value.length() <= 80 ? value : value.substring(0, 80);
    }
}
