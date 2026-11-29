package com.handigital.talenthiring.applicationservice.exception;

/**
 * A panel outcome that cannot be applied to this application (409). The code
 * says why, and tells Interview Service whether to try again:
 * <ul>
 *   <li>{@code APPLICATION_NOT_IN_INTERVIEW_STAGE} — the application is not where
 *       this action starts from. The only retryable code: it may be on hold.</li>
 *   <li>{@code PANEL_OUTCOME_CONFLICT} — the event's candidate or job is not this application's;</li>
 *   <li>{@code EVENT_ID_CONFLICT} — this eventId already recorded a different action or application.</li>
 * </ul>
 */
public class InterviewPanelOutcomeConflictException extends RuntimeException {

    public static final String APPLICATION_NOT_IN_INTERVIEW_STAGE = "APPLICATION_NOT_IN_INTERVIEW_STAGE";
    public static final String PANEL_OUTCOME_CONFLICT = "PANEL_OUTCOME_CONFLICT";
    public static final String EVENT_ID_CONFLICT = "EVENT_ID_CONFLICT";

    private final String code;

    public InterviewPanelOutcomeConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
