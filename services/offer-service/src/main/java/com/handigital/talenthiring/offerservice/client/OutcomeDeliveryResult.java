package com.handigital.talenthiring.offerservice.client;

/**
 * What one delivery attempt of an offer outcome achieved.
 * {@code safeError} is fixed diagnostic text built by the client — HTTP
 * status, error code, exception type — never a token, header or body.
 */
public record OutcomeDeliveryResult(Kind kind, String safeError) {

    public enum Kind {
        /** Application Service applied the outcome, or already had it. Never send again. */
        DELIVERED,
        /** Worth trying again later (unreachable, timeout, 5xx, 401/403). */
        RETRY,
        /** Will never succeed as is (400/404/409, or a corrupt event); needs a person. */
        PERMANENT
    }

    public static OutcomeDeliveryResult delivered() {
        return new OutcomeDeliveryResult(Kind.DELIVERED, null);
    }

    public static OutcomeDeliveryResult retry(String safeError) {
        return new OutcomeDeliveryResult(Kind.RETRY, safeError);
    }

    public static OutcomeDeliveryResult permanent(String safeError) {
        return new OutcomeDeliveryResult(Kind.PERMANENT, safeError);
    }
}
