package com.handigital.talenthiring.authservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * auth.notification-outbox.relay.* — how the candidate activation relay
 * (candidate_activation_outbox → Notification Service) runs. Same shape and
 * retry philosophy as offer-service's notification relay.
 *
 * @param enabled      run the relay on its own schedule (tests drive it directly)
 * @param interval     pause between relay runs
 * @param initialDelay pause before the first run after startup
 * @param batchSize    events claimed per run
 * @param claimTimeout how long a claimed event is reserved for its worker; must outlast one HTTP call
 * @param maxAttempts  retryable failures before an event is marked FAILED
 * @param backoff      wait after the 1st, 2nd, ... failed attempt; the last value repeats
 */
@ConfigurationProperties("auth.notification-outbox.relay")
public record NotificationRelayProperties(
        boolean enabled,
        Duration interval,
        Duration initialDelay,
        int batchSize,
        Duration claimTimeout,
        int maxAttempts,
        List<Duration> backoff
) {

    public NotificationRelayProperties {
        if (interval == null || interval.isNegative() || interval.isZero()) {
            throw new IllegalStateException("auth.notification-outbox.relay.interval must be positive");
        }
        if (batchSize < 1) {
            throw new IllegalStateException("auth.notification-outbox.relay.batch-size must be at least 1");
        }
        if (claimTimeout == null || claimTimeout.isNegative() || claimTimeout.isZero()) {
            throw new IllegalStateException("auth.notification-outbox.relay.claim-timeout must be positive");
        }
        if (maxAttempts < 1) {
            throw new IllegalStateException("auth.notification-outbox.relay.max-attempts must be at least 1");
        }
        if (backoff == null || backoff.isEmpty() || backoff.stream().anyMatch(d -> d == null || d.isNegative() || d.isZero())) {
            throw new IllegalStateException("auth.notification-outbox.relay.backoff must list at least one positive duration");
        }
        backoff = List.copyOf(backoff);
        initialDelay = initialDelay == null ? Duration.ZERO : initialDelay;
    }

    /** The wait before the next try, after {@code attemptsMade} failed attempts (1-based). */
    public Duration backoffAfter(int attemptsMade) {
        int index = Math.min(Math.max(attemptsMade, 1), backoff.size()) - 1;
        return backoff.get(index);
    }
}
