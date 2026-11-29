package com.handigital.talenthiring.applicationservice.exception;

/**
 * An offer outcome that cannot be applied to this application (409). The
 * code says why:
 * <ul>
 *   <li>{@code OFFER_OUTCOME_CONFLICT} — the offer's candidate or job is not this application's;</li>
 *   <li>{@code OUTCOME_CONFLICT} — the application already records the opposite outcome;</li>
 *   <li>{@code APPLICATION_NOT_IN_OFFER_STAGE} — the application is not SELECTED or NEGOTIATION.</li>
 * </ul>
 */
public class OfferOutcomeConflictException extends RuntimeException {

    public static final String OFFER_OUTCOME_CONFLICT = "OFFER_OUTCOME_CONFLICT";
    public static final String OUTCOME_CONFLICT = "OUTCOME_CONFLICT";
    public static final String APPLICATION_NOT_IN_OFFER_STAGE = "APPLICATION_NOT_IN_OFFER_STAGE";

    private final String code;

    public OfferOutcomeConflictException(String message) {
        this(OFFER_OUTCOME_CONFLICT, message);
    }

    public OfferOutcomeConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
