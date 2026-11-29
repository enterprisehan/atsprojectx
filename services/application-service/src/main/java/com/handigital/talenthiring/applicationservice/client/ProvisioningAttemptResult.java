package com.handigital.talenthiring.applicationservice.client;

/**
 * What one provisioning attempt achieved. {@code safeError} is fixed text
 * built by the relay's clients — the step, an HTTP status, a well-formed error
 * code, an exception type — never a token, header, body, name or email.
 * {@code outcome} is auth-service's provisioning status on success.
 */
public record ProvisioningAttemptResult(Kind kind, String outcome, String safeError) {

    public enum Kind {
        /** auth-service provisioned (or had already provisioned) the account. Never send again. */
        DELIVERED,
        /** Worth trying again later: unreachable, timeout, 5xx, or a service-token auth failure. */
        RETRY,
        /** Will never succeed as is: missing candidate, business conflict, invalid request. */
        PERMANENT
    }

    public static ProvisioningAttemptResult delivered(String outcome) {
        return new ProvisioningAttemptResult(Kind.DELIVERED, outcome, null);
    }

    public static ProvisioningAttemptResult retry(String safeError) {
        return new ProvisioningAttemptResult(Kind.RETRY, null, safeError);
    }

    public static ProvisioningAttemptResult permanent(String safeError) {
        return new ProvisioningAttemptResult(Kind.PERMANENT, null, safeError);
    }
}
