package com.handigital.talenthiring.applicationservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * application.account-provisioning.relay.* — how the candidate account
 * provisioning relay runs. Same shape and bounded-backoff philosophy as
 * offer-service's outbox relays.
 *
 * @param enabled      run on its own schedule (tests drive it directly)
 * @param interval     pause between runs
 * @param initialDelay pause before the first run after startup
 * @param batchSize    events claimed per run
 * @param claimTimeout how long a claimed event is reserved for its worker; must outlast one attempt
 * @param maxAttempts  retryable failures before an event is marked FAILED
 * @param backoff      wait after the 1st, 2nd, ... failed attempt; the last value repeats
 */
@ConfigurationProperties("application.account-provisioning.relay")
public record ProvisioningRelayProperties(
        boolean enabled,
        Duration interval,
        Duration initialDelay,
        int batchSize,
        Duration claimTimeout,
        int maxAttempts,
        List<Duration> backoff
) {

    public ProvisioningRelayProperties {
        if (interval == null || interval.isNegative() || interval.isZero()) {
            throw new IllegalStateException("application.account-provisioning.relay.interval must be positive");
        }
        if (batchSize < 1) {
            throw new IllegalStateException("application.account-provisioning.relay.batch-size must be at least 1");
        }
        if (claimTimeout == null || claimTimeout.isNegative() || claimTimeout.isZero()) {
            throw new IllegalStateException("application.account-provisioning.relay.claim-timeout must be positive");
        }
        if (maxAttempts < 1) {
            throw new IllegalStateException("application.account-provisioning.relay.max-attempts must be at least 1");
        }
        if (backoff == null || backoff.isEmpty() || backoff.stream().anyMatch(d -> d == null || d.isNegative() || d.isZero())) {
            throw new IllegalStateException("application.account-provisioning.relay.backoff must list at least one positive duration");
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
