package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.entity.BillingType;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.RateCardStatus;
import com.handigital.talenthiring.offerservice.exception.InvalidRateCardRequestException;
import com.handigital.talenthiring.offerservice.exception.InvalidRateCardTransitionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The legacy domain/rate_cards rules, ported: category, bases, cap, lifecycle. */
class RateCardRulesTest {

    @Test
    void onlyFreelancerIsFreelance() {
        assertEquals(RateCardRules.FREELANCE, RateCardRules.category(EmploymentType.FREELANCER));
        for (EmploymentType type : EnumSet.complementOf(EnumSet.of(EmploymentType.FREELANCER))) {
            assertEquals(RateCardRules.PAYROLL, RateCardRules.category(type), type.name());
        }
    }

    @Test
    void onlyFreelancerTakesTheRateCardTrack_temporaryStaysOnTheOfferTrack() {
        assertEquals(RateCardRules.RATE_CARD_TRACK, RateCardRules.commercialTrack(EmploymentType.FREELANCER));
        assertEquals(RateCardRules.OFFER_TRACK, RateCardRules.commercialTrack(EmploymentType.TEMPORARY));
        for (EmploymentType type : EnumSet.complementOf(EnumSet.of(EmploymentType.FREELANCER))) {
            assertEquals(RateCardRules.OFFER_TRACK, RateCardRules.commercialTrack(type), type.name());
        }
    }

    @Test
    void offerAvailability_followsTheGuard_butTheTrackNeverDoes() {
        for (EmploymentType type : EmploymentType.values()) {
            assertTrue(RateCardRules.offerAvailable(type, false), type.name());
        }
        assertFalse(RateCardRules.offerAvailable(EmploymentType.FREELANCER, true));
        for (EmploymentType type : EnumSet.complementOf(EnumSet.of(EmploymentType.FREELANCER))) {
            assertTrue(RateCardRules.offerAvailable(type, true), type.name());
        }
        // The intended track is configuration-independent.
        assertEquals(RateCardRules.RATE_CARD_TRACK, RateCardRules.commercialTrack(EmploymentType.FREELANCER));
    }

    @Test
    void consultantIsPayroll() {
        assertEquals(RateCardRules.PAYROLL, RateCardRules.category(EmploymentType.CONSULTANT));
        assertEquals(List.of(BillingType.MONTHLY, BillingType.FIXED),
                RateCardRules.billingTypesFor(EmploymentType.CONSULTANT));
    }

    @Test
    void basesPerCategory() {
        assertEquals(List.of(BillingType.HOURLY, BillingType.DAILY, BillingType.WEEKLY, BillingType.FIXED),
                RateCardRules.billingTypesFor(EmploymentType.FREELANCER));
        assertEquals(List.of(BillingType.MONTHLY, BillingType.FIXED),
                RateCardRules.billingTypesFor(EmploymentType.FULL_TIME));
    }

    /** Category x basis x cap: the cap applies only to time-based freelance bases. */
    @ParameterizedTest
    @EnumSource(BillingType.class)
    void capMatrix(BillingType basis) {
        boolean timeBased = basis != BillingType.FIXED;
        assertEquals(timeBased, RateCardRules.requiresMaxHours(basis, EmploymentType.FREELANCER), basis.name());
        assertFalse(RateCardRules.requiresMaxHours(basis, EmploymentType.FULL_TIME), basis.name());
        assertFalse(RateCardRules.requiresMaxHours(basis, EmploymentType.CONSULTANT), basis.name());
    }

    @Test
    void capRequiredForIsSortedByName() {
        assertEquals(List.of(BillingType.DAILY, BillingType.HOURLY, BillingType.MONTHLY, BillingType.WEEKLY),
                RateCardRules.capRequiredFor());
    }

    @Test
    void onlyHourlyIsAutoInvoiceable() {
        assertEquals(Set.of(BillingType.HOURLY), RateCardRules.AUTO_INVOICEABLE);
    }

    @Test
    void validTermsPass() {
        assertDoesNotThrow(() -> RateCardRules.validateTerms(EmploymentType.FREELANCER, BillingType.HOURLY, 160,
                LocalDate.of(2026, 11, 1), LocalDate.of(2027, 4, 30)));
        assertDoesNotThrow(() -> RateCardRules.validateTerms(EmploymentType.FREELANCER, BillingType.FIXED, null,
                null, null));
        assertDoesNotThrow(() -> RateCardRules.validateTerms(EmploymentType.FULL_TIME, BillingType.MONTHLY, null,
                null, null));
    }

    @Test
    void basisNotLegalForTheTypeIsRejected() {
        InvalidRateCardRequestException ex = assertThrows(InvalidRateCardRequestException.class,
                () -> RateCardRules.validateTerms(EmploymentType.FULL_TIME, BillingType.HOURLY, null, null, null));
        assertTrue(ex.getMessage().contains("HOURLY billing is not available"));
        assertThrows(InvalidRateCardRequestException.class,
                () -> RateCardRules.validateTerms(EmploymentType.FREELANCER, BillingType.MONTHLY, 160, null, null));
    }

    @Test
    void capIsRequiredOnlyWhereItApplies() {
        assertThrows(InvalidRateCardRequestException.class,
                () -> RateCardRules.validateTerms(EmploymentType.FREELANCER, BillingType.DAILY, null, null, null));
        assertThrows(InvalidRateCardRequestException.class,
                () -> RateCardRules.validateTerms(EmploymentType.FREELANCER, BillingType.FIXED, 10, null, null));
        assertThrows(InvalidRateCardRequestException.class,
                () -> RateCardRules.validateTerms(EmploymentType.FULL_TIME, BillingType.MONTHLY, 160, null, null));
    }

    @Test
    void endBeforeStartIsRejected() {
        assertThrows(InvalidRateCardRequestException.class,
                () -> RateCardRules.validateTerms(EmploymentType.FULL_TIME, BillingType.MONTHLY, null,
                        LocalDate.of(2026, 12, 1), LocalDate.of(2026, 11, 30)));
    }

    @Test
    void transitionTable() {
        assertTrue(RateCardRules.canTransition(RateCardStatus.DRAFT, RateCardStatus.SENT));
        assertTrue(RateCardRules.canTransition(RateCardStatus.DRAFT, RateCardStatus.WITHDRAWN));
        assertTrue(RateCardRules.canTransition(RateCardStatus.SENT, RateCardStatus.ACCEPTED));
        assertTrue(RateCardRules.canTransition(RateCardStatus.SENT, RateCardStatus.REVISION_REQUESTED));
        assertTrue(RateCardRules.canTransition(RateCardStatus.SENT, RateCardStatus.WITHDRAWN));
        assertTrue(RateCardRules.canTransition(RateCardStatus.REVISION_REQUESTED, RateCardStatus.SENT));
        assertTrue(RateCardRules.canTransition(RateCardStatus.REVISION_REQUESTED, RateCardStatus.WITHDRAWN));

        assertFalse(RateCardRules.canTransition(RateCardStatus.DRAFT, RateCardStatus.ACCEPTED));
        assertFalse(RateCardRules.canTransition(RateCardStatus.REVISION_REQUESTED, RateCardStatus.DRAFT));
        for (RateCardStatus to : RateCardStatus.values()) {
            assertFalse(RateCardRules.canTransition(RateCardStatus.ACCEPTED, to), "ACCEPTED is terminal");
            assertFalse(RateCardRules.canTransition(RateCardStatus.WITHDRAWN, to), "WITHDRAWN is terminal");
        }
        assertThrows(InvalidRateCardTransitionException.class,
                () -> RateCardRules.requireTransition(RateCardStatus.ACCEPTED, RateCardStatus.WITHDRAWN));
    }

    @Test
    void editableAndLiveStates() {
        assertEquals(EnumSet.of(RateCardStatus.DRAFT, RateCardStatus.REVISION_REQUESTED), RateCardRules.EDITABLE);
        assertEquals(EnumSet.complementOf(EnumSet.of(RateCardStatus.WITHDRAWN)), RateCardRules.LIVE);
        assertEquals(EnumSet.of(RateCardStatus.DRAFT, RateCardStatus.SENT, RateCardStatus.REVISION_REQUESTED),
                RateCardRules.NEGOTIATING);
    }

    @Test
    void hrmsMapping() {
        assertEquals("Full Time", EmploymentTypes.toHrms(EmploymentType.FULL_TIME).orElseThrow());
        assertEquals("Part Time", EmploymentTypes.toHrms(EmploymentType.PART_TIME).orElseThrow());
        assertEquals("Contract", EmploymentTypes.toHrms(EmploymentType.CONTRACT).orElseThrow());
        assertEquals("Consultant", EmploymentTypes.toHrms(EmploymentType.CONSULTANT).orElseThrow());
        assertEquals("Intern", EmploymentTypes.toHrms(EmploymentType.INTERNSHIP).orElseThrow());
        assertEquals("Freelancer", EmploymentTypes.toHrms(EmploymentType.FREELANCER).orElseThrow());
        assertTrue(EmploymentTypes.toHrms(EmploymentType.TEMPORARY).isEmpty(), "TEMPORARY has no HRMS value (Q1)");
    }
}
