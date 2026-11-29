package com.handigital.talenthiring.interviewservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * interview.outbox.relay.* — how the panel-outcome relay runs.
 *
 * @param enabled      schedule the relay (tests turn it off and drive it directly)
 * @param interval     pause between relay runs
 * @param initialDelay pause before the first run after startup
 * @param batchSize    events claimed per run
 * @param claimTimeout how long a claimed event is reserved for its worker. One
 *                     worker delivers its whole batch in turn, so this must outlast
 *                     the batch; see {@link #requireLeaseCoversBatch}. If the worker
 *                     dies, the event becomes due again after this.
 * @param maxAttempts  retryable failures before an event is marked FAILED
 * @param backoff      wait after the 1st, 2nd, ... failed attempt; the last value
 *                     repeats (5s, 30s, 2m, 10m, then hourly)
 * @param maxAbandonedClaims claims in a row that may end with no recorded result
 *                     before an event is marked FAILED, so one that keeps killing
 *                     its worker stops being sent. Unset means 5.
 */
@ConfigurationProperties("interview.outbox.relay")
public record OutboxRelayProperties(
        boolean enabled,
        Duration interval,
        Duration initialDelay,
        int batchSize,
        Duration claimTimeout,
        int maxAttempts,
        List<Duration> backoff,
        Integer maxAbandonedClaims
) {

    public OutboxRelayProperties {
        if (interval == null || interval.isNegative() || interval.isZero()) {
            throw new IllegalStateException("interview.outbox.relay.interval must be positive");
        }
        if (batchSize < 1) {
            throw new IllegalStateException("interview.outbox.relay.batch-size must be at least 1");
        }
        if (claimTimeout == null || claimTimeout.isNegative() || claimTimeout.isZero()) {
            throw new IllegalStateException("interview.outbox.relay.claim-timeout must be positive");
        }
        if (maxAttempts < 1) {
            throw new IllegalStateException("interview.outbox.relay.max-attempts must be at least 1");
        }
        if (backoff == null || backoff.isEmpty() || backoff.stream().anyMatch(d -> d == null || d.isNegative())) {
            throw new IllegalStateException("interview.outbox.relay.backoff must list at least one non-negative duration");
        }
        backoff = List.copyOf(backoff);
        maxAbandonedClaims = maxAbandonedClaims == null ? 5 : maxAbandonedClaims;
        if (maxAbandonedClaims < 1) {
            throw new IllegalStateException("interview.outbox.relay.max-abandoned-claims must be at least 1");
        }
        initialDelay = initialDelay == null ? Duration.ZERO : initialDelay;
    }

    /**
     * Refuses a lease shorter than the worst case for one batch, delivered one
     * event at a time. A shorter lease would let a healthy worker's later events be
     * claimed again while it is still working through them.
     */
    public void requireLeaseCoversBatch(Duration connectTimeout, Duration readTimeout) {
        Duration worstCase = connectTimeout.plus(readTimeout).multipliedBy(batchSize);
        if (claimTimeout.compareTo(worstCase) <= 0) {
            throw new IllegalStateException("interview.outbox.relay.claim-timeout (" + claimTimeout
                    + ") must exceed batch-size x (connect + read timeout) = " + worstCase);
        }
    }

    /** The wait before the next try, after {@code attemptsMade} failed attempts (1-based). */
    public Duration backoffAfter(int attemptsMade) {
        int index = Math.min(Math.max(attemptsMade, 1), backoff.size()) - 1;
        return backoff.get(index);
    }
}
