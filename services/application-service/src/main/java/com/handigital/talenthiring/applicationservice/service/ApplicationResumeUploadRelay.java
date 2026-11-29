package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.client.ApplicationResumeUploadClient;
import com.handigital.talenthiring.applicationservice.client.ResumeUploadAttemptResult;
import com.handigital.talenthiring.applicationservice.config.ResumeUploadRelayProperties;
import com.handigital.talenthiring.applicationservice.entity.ApplicationResumeUploadEvent.Status;
import com.handigital.talenthiring.applicationservice.service.ResumeUploadOutboxStore.ClaimedUpload;
import com.handigital.talenthiring.applicationservice.service.ResumeUploadOutboxStore.Housekeeping;
import com.handigital.talenthiring.applicationservice.service.ResumeUploadOutboxStore.PreparedUpload;
import org.slf4j.Logger;
import org.slf4j.MDC;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Delivers queued resumes to document-service (Phase B, F2). Each run:
 * housekeeping, claim due rows (short transaction), then per row: reload the
 * committed application and its bytes (short read-only transaction), upload
 * with NO transaction held (ApplicationResumeUploadClient mints a token bound
 * to that application), record the outcome (short transaction). Safe with
 * several instances: SKIP LOCKED and the claim timeout keep workers apart,
 * and document-service's replay semantics are the final defence — a retry of
 * the same bytes returns the same document id, never a second resume.
 *
 * Logs carry identifiers and fixed error codes only — never a token,
 * filename or byte of content. A FAILED row is logged at ERROR for operators.
 */
@Component
public class ApplicationResumeUploadRelay {

    private static final Logger log = LoggerFactory.getLogger(ApplicationResumeUploadRelay.class);

    public record RunSummary(int claimed, int delivered, int retrying, int failed, int expired, int deleted) {
    }

    private final ResumeUploadOutboxStore store;
    private final ApplicationResumeUploadClient client;

    public ApplicationResumeUploadRelay(ResumeUploadOutboxStore store,
                                        ApplicationResumeUploadClient client,
                                        ResumeUploadRelayProperties properties,
                                        @Value("${application.resume-upload.connect-timeout:2s}") Duration connectTimeout,
                                        @Value("${application.resume-upload.read-timeout:60s}") Duration readTimeout) {
        // The claim must outlast one upload, or a slow attempt could be claimed twice.
        if (properties.claimTimeout().compareTo(connectTimeout.plus(readTimeout)) <= 0) {
            throw new IllegalStateException("application.resume-upload.relay.claim-timeout must exceed "
                    + "connect + read timeout");
        }
        this.store = store;
        this.client = client;
    }

    public RunSummary runOnce(OffsetDateTime now) {
        Housekeeping housekeeping = store.housekeep(now);
        if (housekeeping.expired() > 0) {
            log.error("Resume uploads EXPIRED while pending (needs attention): count={}", housekeeping.expired());
        }

        List<ClaimedUpload> claimed = store.claimDue(now);
        int delivered = 0;
        int retrying = 0;
        int failed = 0;
        for (ClaimedUpload upload : claimed) {
            PreparedUpload prepared = store.prepare(upload);
            if (prepared == null) {
                continue;
            }
            MDC.put("correlationId", upload.id().toString());
            try {
                ResumeUploadAttemptResult result = prepared.failureCode() != null
                    ? ResumeUploadAttemptResult.permanent(prepared.failureCode())
                    : client.upload(prepared.application(), prepared.originalFilename(), prepared.content());
            Status status = store.record(upload, result, OffsetDateTime.now());
            int attempt = upload.attempts() + 1;
            if (status == Status.DELIVERED) {
                delivered++;
                log.info("Resume uploaded: outboxId={} applicationId={} documentId={} attempt={}",
                        upload.id(), upload.applicationId(), result.documentId(), attempt);
            } else if (status == Status.FAILED) {
                failed++;
                log.error("Resume upload FAILED (needs attention): outboxId={} applicationId={} tenant={} attempt={} "
                        + "error={}", upload.id(), upload.applicationId(), upload.tenantId(), attempt,
                        result.kind() == ResumeUploadAttemptResult.Kind.DELIVERED
                                ? "APPLICATION_RESUME_CONFLICT" : result.errorCode());
            } else if (status == Status.PENDING) {
                retrying++;
                log.warn("Resume upload will be retried: outboxId={} applicationId={} attempt={} error={}",
                        upload.id(), upload.applicationId(), attempt, result.errorCode());
            }
            } finally {
                MDC.remove("correlationId");
            }
        }
        return new RunSummary(claimed.size(), delivered, retrying, failed,
                housekeeping.expired(), housekeeping.deleted());
    }
}
