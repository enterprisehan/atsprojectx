package com.handigital.talenthiring.applicationservice.service;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Where an application stands for reporting — a port of the Python reference's
 * {@code app/domain/funnel.py} ({@code is_positive}/{@code is_negative}/
 * {@code is_filled}), applied to {@code Application.status}.
 *
 * Python statuses were spaced strings ("L1-SELECTED", "CANDIDATE NO-SHOW");
 * Java stores the {@link ApplicationStatus} enum names ("L1_SELECTED",
 * "CANDIDATE_NO_SHOW"). Statuses are normalised to upper case with '_' as a
 * space before the substring checks, otherwise "NO_SHOW" would never match the
 * Python hint "NO SHOW" and no-shows would silently count as in-pipeline.
 *
 * Every status lands in exactly one of the three outcomes: progressed wins
 * over rejected (no current status is both), and anything else — including an
 * unknown legacy string — is in-pipeline, so the outcomes always sum to the
 * application count. {@link #isFilled} is a subset of {@link #PROGRESSED}.
 */
public enum PipelineOutcome {
    PROGRESSED,
    REJECTED,
    IN_PIPELINE;

    /** Python {@code POSITIVE_STATUSES}: progressing or landed, plus RATE_CARD_SENT (Batch 3). */
    static final Set<String> POSITIVE_STATUSES = Set.of(
            ApplicationStatus.SCREENING_SELECTED.name(),
            ApplicationStatus.JD_CONFIRMED.name(),
            ApplicationStatus.L1_SELECTED.name(),
            ApplicationStatus.L2_SELECTED.name(),
            ApplicationStatus.SELECTED.name(),
            ApplicationStatus.RATE_CARD_SENT.name(),
            ApplicationStatus.RATE_CARD_ACCEPTED.name(),
            ApplicationStatus.OFFER_ACCEPTED.name(),
            ApplicationStatus.ON_BOARDED.name(),
            ApplicationStatus.MOVED_TO_HRMS.name(),
            ApplicationStatus.MOVED_TO_FREELANCER.name());

    /**
     * Python {@code FILLED_STATUSES}: a seat is actually taken. Batch 3 adds both
     * rate-card statuses, which follow OFFER_ACCEPTED, so a seat stays filled
     * while its rate card is negotiated (Python kept them in
     * {@code POSITION_CLOSING_STATUSES} for the same reason).
     */
    static final Set<String> FILLED_STATUSES = Set.of(
            ApplicationStatus.OFFER_ACCEPTED.name(),
            ApplicationStatus.RATE_CARD_SENT.name(),
            ApplicationStatus.RATE_CARD_ACCEPTED.name(),
            ApplicationStatus.ON_BOARDED.name(),
            ApplicationStatus.MOVED_TO_HRMS.name(),
            ApplicationStatus.MOVED_TO_FREELANCER.name());

    /** Python {@code NEGATIVE_HINTS}, matched as substrings of the normalised status. */
    static final List<String> NEGATIVE_HINTS = List.of(
            "REJECT", "DECLINE", "DROP", "DUPLICATE", "NO SHOW", "NO-SHOW");

    public static PipelineOutcome of(String status) {
        String key = enumKey(status);
        if (POSITIVE_STATUSES.contains(key)) {
            return PROGRESSED;
        }
        String spaced = key.replace('_', ' ');
        for (String hint : NEGATIVE_HINTS) {
            if (spaced.contains(hint)) {
                return REJECTED;
            }
        }
        return IN_PIPELINE;
    }

    public static boolean isFilled(String status) {
        return FILLED_STATUSES.contains(enumKey(status));
    }

    /** "l1-selected" / "L1 SELECTED" / "L1_SELECTED" all compare as "L1_SELECTED". */
    private static String enumKey(String status) {
        if (status == null) {
            return "";
        }
        return status.trim().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
    }
}
