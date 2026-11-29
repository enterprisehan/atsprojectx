package com.handigital.talenthiring.applicationservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * application.resume-upload.relay.* — how the resume upload relay
 * (application_resume_upload_outbox, V13) runs. Same shape and bounded
 * backoff as the candidate account provisioning relay.
 *
 * @param enabled            run on its own schedule; OFF by default (RESUME_UPLOAD_RELAY_ENABLED)
 * @param interval           pause between runs
 * @param initialDelay       pause before the first run after startup
 * @param batchSize          rows claimed per run; each may carry up to 10 MB, so keep it small
 * @param claimTimeout       how long a claimed row is reserved for its worker; must outlast one upload
 * @param maxAttempts        retryable failures before a row is marked FAILED
 * @param backoff            wait after the 1st, 2nd, ... failed attempt; the last value repeats
 * @param maxPendingAge      a PENDING row older than this is FAILED (EXPIRED) and loses its bytes
 * @param deliveredRetention DELIVERED rows (no bytes) are deleted this long after delivery
 */
@ConfigurationProperties("application.resume-upload.relay")
public record ResumeUploadRelayProperties(
        boolean enabled,
        Duration interval,
        Duration initialDelay,
        int batchSize,
        Duration claimTimeout,
        int maxAttempts,
        List<Duration> backoff,
        Duration maxPendingAge,
        Duration deliveredRetention
) {

    private static final String PREFIX = "application.resume-upload.relay.";

    public ResumeUploadRelayProperties {
        requirePositive(interval, "interval");
        requirePositive(claimTimeout, "claim-timeout");
        requirePositive(maxPendingAge, "max-pending-age");
        requirePositive(deliveredRetention, "delivered-retention");
        if (batchSize < 1) {
            throw new IllegalStateException(PREFIX + "batch-size must be at least 1");
        }
        if (maxAttempts < 1) {
            throw new IllegalStateException(PREFIX + "max-attempts must be at least 1");
        }
        if (backoff == null || backoff.isEmpty() || backoff.stream().anyMatch(d -> d == null || d.isNegative() || d.isZero())) {
            throw new IllegalStateException(PREFIX + "backoff must list at least one positive duration");
        }
        if (maxPendingAge.compareTo(claimTimeout) <= 0) {
            throw new IllegalStateException(PREFIX + "max-pending-age must exceed claim-timeout");
        }
        backoff = List.copyOf(backoff);
        initialDelay = initialDelay == null ? Duration.ZERO : initialDelay;
    }

    /** The wait before the next try, after {@code attemptsMade} failed attempts (1-based). */
    public Duration backoffAfter(int attemptsMade) {
        int index = Math.min(Math.max(attemptsMade, 1), backoff.size()) - 1;
        return backoff.get(index);
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalStateException(PREFIX + name + " must be positive");
        }
    }
}
