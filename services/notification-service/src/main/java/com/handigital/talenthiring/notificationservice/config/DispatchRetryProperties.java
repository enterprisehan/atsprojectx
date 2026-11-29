package com.handigital.talenthiring.notificationservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * notification.dispatch.* — how the dispatcher retries and recovers claims.
 * Same shape and bounded-backoff philosophy as the producers' outbox relays
 * (offer-service, auth-service, application-service).
 *
 * @param claimTimeout how long a PROCESSING claim is honoured; after that a
 *                     dispatcher that died mid-attempt no longer blocks the
 *                     notification. Must outlast one delivery attempt.
 * @param maxAttempts  attempts (delivery_attempts rows) before a retryable
 *                     failure is final and the notification FAILED
 * @param backoff      wait after the 1st, 2nd, ... failed attempt; the last value repeats
 */
@ConfigurationProperties("notification.dispatch")
public record DispatchRetryProperties(
        Duration claimTimeout,
        Integer maxAttempts,
        List<Duration> backoff
) {

    public static final Duration DEFAULT_CLAIM_TIMEOUT = Duration.ofMinutes(5);
    public static final int DEFAULT_MAX_ATTEMPTS = 28;
    public static final List<Duration> DEFAULT_BACKOFF = List.of(Duration.ofSeconds(5), Duration.ofSeconds(30),
            Duration.ofMinutes(2), Duration.ofMinutes(10), Duration.ofHours(1));

    public DispatchRetryProperties {
        claimTimeout = claimTimeout == null ? DEFAULT_CLAIM_TIMEOUT : claimTimeout;
        maxAttempts = maxAttempts == null ? DEFAULT_MAX_ATTEMPTS : maxAttempts;
        backoff = backoff == null || backoff.isEmpty() ? DEFAULT_BACKOFF : List.copyOf(backoff);
        if (claimTimeout.isNegative() || claimTimeout.isZero()) {
            throw new IllegalStateException("notification.dispatch.claim-timeout must be positive");
        }
        if (maxAttempts < 1) {
            throw new IllegalStateException("notification.dispatch.max-attempts must be at least 1");
        }
        if (backoff.stream().anyMatch(delay -> delay == null || delay.isNegative() || delay.isZero())) {
            throw new IllegalStateException("notification.dispatch.backoff must list only positive durations");
        }
    }

    /** The wait before the next try, after {@code attemptsMade} attempts (1-based). */
    public Duration backoffAfter(int attemptsMade) {
        int index = Math.min(Math.max(attemptsMade, 1), backoff.size()) - 1;
        return backoff.get(index);
    }
}
