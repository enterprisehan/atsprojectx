package com.handigital.talenthiring.applicationservice.exception;

/**
 * A rate-card milestone that cannot be applied to this application (409). The
 * code says why, and tells Offer Service whether to try again:
 * <ul>
 *   <li>{@code RATE_CARD_NOT_SENT} — an acceptance arrived before its send was
 *       applied. The only retryable code: the send may still be on its way.</li>
 *   <li>{@code HIRING_OUTCOME_CONFLICT} — the event's candidate or job is not this application's;</li>
 *   <li>{@code EVENT_ID_CONFLICT} — this eventId already recorded a different event or application;</li>
 *   <li>{@code APPLICATION_NOT_IN_RATE_CARD_STAGE} — the application is not at a stage this milestone follows.</li>
 * </ul>
 */
public class HiringOutcomeConflictException extends RuntimeException {

    public static final String RATE_CARD_NOT_SENT = "RATE_CARD_NOT_SENT";
    public static final String HIRING_OUTCOME_CONFLICT = "HIRING_OUTCOME_CONFLICT";
    public static final String EVENT_ID_CONFLICT = "EVENT_ID_CONFLICT";
    public static final String APPLICATION_NOT_IN_RATE_CARD_STAGE = "APPLICATION_NOT_IN_RATE_CARD_STAGE";

    private final String code;

    public HiringOutcomeConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
