package com.handigital.talenthiring.applicationservice.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CandidateStatusMapperTest {

    @Test
    @DisplayName("Every internal ApplicationStatus has an explicit candidate-facing mapping")
    void everyInternalStatusHasAnExplicitMapping() {
        Map<ApplicationStatus, CandidateApplicationStatus> mappings = CandidateStatusMapper.getAllMappings();

        // Exactly the 36 internal ApplicationStatus enum values
        assertThat(mappings.keySet())
                .containsExactlyInAnyOrder(ApplicationStatus.values());
    }

    @ParameterizedTest
    @EnumSource(ApplicationStatus.class)
    @DisplayName("No raw internal status leaks when mapped via CandidateStatusMapper")
    void noInternalStatusLeaks(ApplicationStatus internalStatus) {
        CandidateApplicationStatus candidateStatus = CandidateStatusMapper.toCandidateStatus(internalStatus);

        assertThat(candidateStatus).isNotNull();
        assertThat(candidateStatus.getLabel()).isNotBlank();

        // For any internal status that is internal-only, ensure it does not map to its raw internal name
        Set<ApplicationStatus> statusesWhoseInternalNameIsIdenticalToCandidateStatus = EnumSet.of(
                ApplicationStatus.SELECTED,
                ApplicationStatus.OFFER_ACCEPTED
        );

        if (!statusesWhoseInternalNameIsIdenticalToCandidateStatus.contains(internalStatus)) {
            assertThat(candidateStatus.name())
                    .as("Internal status %s must not leak its raw name", internalStatus)
                    .isNotEqualTo(internalStatus.name());
        }
    }

    @Test
    @DisplayName("Verify specific lifecycle status mappings")
    void verifyLifecycleCategoryMappings() {
        // Initial screening & review
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.SCREENING))
                .isEqualTo(CandidateApplicationStatus.UNDER_REVIEW);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.HIRING_MANAGER_REVIEW))
                .isEqualTo(CandidateApplicationStatus.UNDER_REVIEW);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.HOLD))
                .isEqualTo(CandidateApplicationStatus.UNDER_REVIEW);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.CANDIDATE_HOLD))
                .isEqualTo(CandidateApplicationStatus.UNDER_REVIEW);

        // Shortlisted & Candidate Action
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.SCREENING_SELECTED))
                .isEqualTo(CandidateApplicationStatus.SHORTLISTED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.JD_CONFIRMED))
                .isEqualTo(CandidateApplicationStatus.SHORTLISTED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.INTERVIEW_READY))
                .isEqualTo(CandidateApplicationStatus.SHORTLISTED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.JD_SHARED))
                .isEqualTo(CandidateApplicationStatus.ACTION_REQUIRED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.RATE_CARD_SENT))
                .isEqualTo(CandidateApplicationStatus.ACTION_REQUIRED);

        // Interview rounds & scheduling
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.L1_SCHEDULE))
                .isEqualTo(CandidateApplicationStatus.INTERVIEW);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.L1_FEEDBACK))
                .isEqualTo(CandidateApplicationStatus.INTERVIEW);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.L1_SELECTED))
                .isEqualTo(CandidateApplicationStatus.INTERVIEW);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.L2_SCHEDULE))
                .isEqualTo(CandidateApplicationStatus.INTERVIEW);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.L2_FEEDBACK))
                .isEqualTo(CandidateApplicationStatus.INTERVIEW);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.L2_SELECTED))
                .isEqualTo(CandidateApplicationStatus.INTERVIEW);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.CANDIDATE_RESCHEDULE))
                .isEqualTo(CandidateApplicationStatus.INTERVIEW);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.PANEL_RESCHEDULE))
                .isEqualTo(CandidateApplicationStatus.INTERVIEW);

        // Final reviews
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.HR_ROUND))
                .isEqualTo(CandidateApplicationStatus.FINAL_REVIEW);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.MANAGERIAL_ROUND))
                .isEqualTo(CandidateApplicationStatus.FINAL_REVIEW);

        // Offer discussion & selection
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.NEGOTIATION))
                .isEqualTo(CandidateApplicationStatus.OFFER_DISCUSSION);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.SELECTED))
                .isEqualTo(CandidateApplicationStatus.SELECTED);

        // Offer accepted & onboarding
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.OFFER_ACCEPTED))
                .isEqualTo(CandidateApplicationStatus.OFFER_ACCEPTED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.RATE_CARD_ACCEPTED))
                .isEqualTo(CandidateApplicationStatus.OFFER_ACCEPTED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.ON_BOARDED))
                .isEqualTo(CandidateApplicationStatus.OFFER_ACCEPTED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.MOVED_TO_HRMS))
                .isEqualTo(CandidateApplicationStatus.OFFER_ACCEPTED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.MOVED_TO_FREELANCER))
                .isEqualTo(CandidateApplicationStatus.OFFER_ACCEPTED);

        // Rejections - mapped to generic safe NOT_SELECTED
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.SCREEN_REJECTED))
                .isEqualTo(CandidateApplicationStatus.NOT_SELECTED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.L1_REJECTED))
                .isEqualTo(CandidateApplicationStatus.NOT_SELECTED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.L2_REJECTED))
                .isEqualTo(CandidateApplicationStatus.NOT_SELECTED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.OFFER_REJECTED))
                .isEqualTo(CandidateApplicationStatus.NOT_SELECTED);

        // Closed / Dropped / Inactive - mapped to generic safe APPLICATION_CLOSED
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.JD_DECLINED))
                .isEqualTo(CandidateApplicationStatus.APPLICATION_CLOSED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.OFFER_DECLINED))
                .isEqualTo(CandidateApplicationStatus.APPLICATION_CLOSED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.OFFERED_DECLINED))
                .isEqualTo(CandidateApplicationStatus.APPLICATION_CLOSED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.NO_SHOW))
                .isEqualTo(CandidateApplicationStatus.APPLICATION_CLOSED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.CANDIDATE_NO_SHOW))
                .isEqualTo(CandidateApplicationStatus.APPLICATION_CLOSED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.DROP))
                .isEqualTo(CandidateApplicationStatus.APPLICATION_CLOSED);
        assertThat(CandidateStatusMapper.toCandidateStatus(ApplicationStatus.DUPLICATE))
                .isEqualTo(CandidateApplicationStatus.APPLICATION_CLOSED);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "UNKNOWN_STATUS", "INVALID", "null", "undefined"})
    @DisplayName("Unknown, null, blank or invalid statuses fail safely to UNDER_REVIEW")
    void unknownStatusFailsSafelyToUnderReview(String unknownStatus) {
        CandidateApplicationStatus result = CandidateStatusMapper.toCandidateStatus(unknownStatus);
        assertThat(result).isEqualTo(CandidateApplicationStatus.UNDER_REVIEW);
        assertThat(result.getLabel()).isEqualTo("Under Review");
    }

    @ParameterizedTest
    @EnumSource(CandidateApplicationStatus.class)
    @DisplayName("CandidateApplicationStatus names passed as string are recognized idempotently")
    void candidateStatusNamesAreRecognizedIdempotently(CandidateApplicationStatus candidateStatus) {
        assertThat(CandidateStatusMapper.toCandidateStatus(candidateStatus.name()))
                .isEqualTo(candidateStatus);
        assertThat(CandidateStatusMapper.toCandidateStatus(candidateStatus.name().toLowerCase()))
                .isEqualTo(candidateStatus);
    }

    @Test
    @DisplayName("Null ApplicationStatus enum reference fails safely to UNDER_REVIEW")
    void nullEnumFailsSafely() {
        assertThat(CandidateStatusMapper.toCandidateStatus((ApplicationStatus) null))
                .isEqualTo(CandidateApplicationStatus.UNDER_REVIEW);
    }
}
