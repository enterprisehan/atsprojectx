package com.handigital.talenthiring.applicationservice.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static com.handigital.talenthiring.applicationservice.service.PipelineOutcome.IN_PIPELINE;
import static com.handigital.talenthiring.applicationservice.service.PipelineOutcome.PROGRESSED;
import static com.handigital.talenthiring.applicationservice.service.PipelineOutcome.REJECTED;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins every {@link ApplicationStatus} to the outcome Python's
 * {@code app/domain/funnel.py} gives its spaced equivalent. A new enum value
 * fails {@link #everyStatusHasAnExpectedOutcome} until it is classified here.
 */
class PipelineOutcomeTest {

    private static final Map<ApplicationStatus, PipelineOutcome> EXPECTED = new EnumMap<>(ApplicationStatus.class);
    // Batch 3: both rate-card statuses follow OFFER_ACCEPTED, so they hold the seat too.
    private static final Set<ApplicationStatus> FILLED = EnumSet.of(
            ApplicationStatus.OFFER_ACCEPTED, ApplicationStatus.RATE_CARD_SENT, ApplicationStatus.RATE_CARD_ACCEPTED,
            ApplicationStatus.ON_BOARDED, ApplicationStatus.MOVED_TO_HRMS, ApplicationStatus.MOVED_TO_FREELANCER);

    static {
        // Python POSITIVE_STATUSES, plus RATE_CARD_SENT (Batch 3)
        for (ApplicationStatus s : EnumSet.of(
                ApplicationStatus.SCREENING_SELECTED, ApplicationStatus.JD_CONFIRMED,
                ApplicationStatus.L1_SELECTED, ApplicationStatus.L2_SELECTED, ApplicationStatus.SELECTED,
                ApplicationStatus.RATE_CARD_SENT, ApplicationStatus.RATE_CARD_ACCEPTED, ApplicationStatus.OFFER_ACCEPTED,
                ApplicationStatus.ON_BOARDED, ApplicationStatus.MOVED_TO_HRMS,
                ApplicationStatus.MOVED_TO_FREELANCER)) {
            EXPECTED.put(s, PROGRESSED);
        }
        // Python NEGATIVE_HINTS: REJECT, DECLINE, DROP, DUPLICATE, NO SHOW, NO-SHOW
        for (ApplicationStatus s : EnumSet.of(
                ApplicationStatus.SCREEN_REJECTED, ApplicationStatus.JD_DECLINED,
                ApplicationStatus.L1_REJECTED, ApplicationStatus.L2_REJECTED,
                ApplicationStatus.OFFER_REJECTED, ApplicationStatus.OFFER_DECLINED,
                ApplicationStatus.OFFERED_DECLINED, ApplicationStatus.NO_SHOW,
                ApplicationStatus.CANDIDATE_NO_SHOW, ApplicationStatus.DROP,
                ApplicationStatus.DUPLICATE)) {
            EXPECTED.put(s, REJECTED);
        }
        // Everything else is still moving (or paused) — Python's remainder.
        for (ApplicationStatus s : EnumSet.of(
                ApplicationStatus.SCREENING, ApplicationStatus.HIRING_MANAGER_REVIEW,
                ApplicationStatus.INTERVIEW_READY,
                ApplicationStatus.JD_SHARED, ApplicationStatus.L1_SCHEDULE, ApplicationStatus.L1_FEEDBACK,
                ApplicationStatus.L2_SCHEDULE, ApplicationStatus.L2_FEEDBACK,
                ApplicationStatus.HR_ROUND, ApplicationStatus.MANAGERIAL_ROUND,
                ApplicationStatus.NEGOTIATION, ApplicationStatus.CANDIDATE_RESCHEDULE,
                ApplicationStatus.PANEL_RESCHEDULE, ApplicationStatus.HOLD,
                ApplicationStatus.CANDIDATE_HOLD)) {
            EXPECTED.put(s, IN_PIPELINE);
        }
    }

    @Test
    void everyStatusHasAnExpectedOutcome() {
        assertThat(EXPECTED.keySet()).containsExactlyInAnyOrder(ApplicationStatus.values());
    }

    @ParameterizedTest
    @EnumSource(ApplicationStatus.class)
    void classifiesEveryStatusLikePython(ApplicationStatus status) {
        assertThat(PipelineOutcome.of(status.name())).isEqualTo(EXPECTED.get(status));
    }

    @ParameterizedTest
    @EnumSource(ApplicationStatus.class)
    void filledIsExactlyTheSeatHoldingStatuses_andAlwaysProgressed(ApplicationStatus status) {
        boolean filled = PipelineOutcome.isFilled(status.name());
        assertThat(filled).isEqualTo(FILLED.contains(status));
        if (filled) {
            assertThat(PipelineOutcome.of(status.name())).isEqualTo(PROGRESSED);
        }
    }

    @Test
    void underscoredNoShowsAreRejected_notMissedByTheSpacedPythonHint() {
        assertThat(PipelineOutcome.of("NO_SHOW")).isEqualTo(REJECTED);
        assertThat(PipelineOutcome.of("CANDIDATE_NO_SHOW")).isEqualTo(REJECTED);
    }

    @Test
    void pythonSpellingsClassifyTheSameAsTheEnumNames() {
        assertThat(PipelineOutcome.of("L1-SELECTED")).isEqualTo(PROGRESSED);
        assertThat(PipelineOutcome.of("screening selected")).isEqualTo(PROGRESSED);
        assertThat(PipelineOutcome.of("CANDIDATE NO-SHOW")).isEqualTo(REJECTED);
        assertThat(PipelineOutcome.of("OFFERED - DECLINED")).isEqualTo(REJECTED);
        assertThat(PipelineOutcome.isFilled("on-boarded")).isTrue();
    }

    @Test
    void unknownAndBlankStatusesStayInPipeline() {
        assertThat(PipelineOutcome.of(null)).isEqualTo(IN_PIPELINE);
        assertThat(PipelineOutcome.of("")).isEqualTo(IN_PIPELINE);
        assertThat(PipelineOutcome.of("SOMETHING_NEW")).isEqualTo(IN_PIPELINE);
        assertThat(PipelineOutcome.isFilled(null)).isFalse();
    }

    @Test
    void noStatusIsBothPositiveAndNegative() {
        for (String positive : PipelineOutcome.POSITIVE_STATUSES) {
            String spaced = positive.replace('_', ' ');
            assertThat(PipelineOutcome.NEGATIVE_HINTS).noneMatch(spaced::contains);
        }
    }
}
