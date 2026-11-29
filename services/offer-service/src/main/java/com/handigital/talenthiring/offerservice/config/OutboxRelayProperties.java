package com.handigital.talenthiring.offerservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * offer.outbox.relay.* — how the offer-outcome relay runs.
 *
 * @param enabled      schedule the relay (tests turn it off and drive it directly)
 * @param interval     pause between relay runs
 * @param initialDelay pause before the first run after startup
 * @param batchSize    events claimed per run
 * @param claimTimeout how long a claimed event is reserved for the worker
 *                     delivering it; must outlast one HTTP call. If the worker
 *                     dies, the event becomes due again after this.
 * @param maxAttempts  retryable failures before an event is marked FAILED
 * @param backoff      wait after the 1st, 2nd, ... failed attempt; the last
 *                     value repeats (Phase 10A: 5s, 30s, 2m, 10m, then hourly)
 * @param rateCardEventsEnabled deliver RateCardSent / RateCardAccepted (Batch 3).
 *                     false is the rollback switch: those rows stay PENDING,
 *                     untouched, until it is turned back on. Offer outcomes are
 *                     unaffected. Unset means true.
 */
@ConfigurationProperties("offer.outbox.relay")
public record OutboxRelayProperties(
        boolean enabled,
        Duration interval,
        Duration initialDelay,
        int batchSize,
        Duration claimTimeout,
        int maxAttempts,
        List<Duration> backoff,
        Boolean rateCardEventsEnabled
) {

    public OutboxRelayProperties {
        if (interval == null || interval.isNegative() || interval.isZero()) {
            throw new IllegalStateException("offer.outbox.relay.interval must be positive");
        }
        if (batchSize < 1) {
            throw new IllegalStateException("offer.outbox.relay.batch-size must be at least 1");
        }
        if (claimTimeout == null || claimTimeout.isNegative() || claimTimeout.isZero()) {
            throw new IllegalStateException("offer.outbox.relay.claim-timeout must be positive");
        }
        if (maxAttempts < 1) {
            throw new IllegalStateException("offer.outbox.relay.max-attempts must be at least 1");
        }
        if (backoff == null || backoff.isEmpty() || backoff.stream().anyMatch(d -> d == null || d.isNegative())) {
            throw new IllegalStateException("offer.outbox.relay.backoff must list at least one non-negative duration");
        }
        backoff = List.copyOf(backoff);
        initialDelay = initialDelay == null ? Duration.ZERO : initialDelay;
        rateCardEventsEnabled = rateCardEventsEnabled == null || rateCardEventsEnabled;
    }

    /** The wait before the next try, after {@code attemptsMade} failed attempts (1-based). */
    public Duration backoffAfter(int attemptsMade) {
        int index = Math.min(Math.max(attemptsMade, 1), backoff.size()) - 1;
        return backoff.get(index);
    }
}
