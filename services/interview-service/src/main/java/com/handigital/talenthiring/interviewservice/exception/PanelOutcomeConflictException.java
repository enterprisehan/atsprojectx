package com.handigital.talenthiring.interviewservice.exception;

/** The panel-outcome retry cannot apply to this interview's current state (409). The code says why. */
public class PanelOutcomeConflictException extends RuntimeException {

    public static final String ALREADY_PENDING = "ALREADY_PENDING";
    public static final String ALREADY_DELIVERED = "ALREADY_DELIVERED";
    public static final String ALREADY_SATISFIED = "ALREADY_SATISFIED";
    public static final String ALREADY_ADVANCED = "ALREADY_ADVANCED";
    public static final String NOT_APPLICABLE = "NOT_APPLICABLE";
    public static final String NO_FEEDBACK = "NO_FEEDBACK";

    private final String code;

    public PanelOutcomeConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
