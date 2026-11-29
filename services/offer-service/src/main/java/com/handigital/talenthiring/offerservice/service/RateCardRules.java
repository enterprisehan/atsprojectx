package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.entity.BillingType;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.RateCardStatus;
import com.handigital.talenthiring.offerservice.exception.InvalidRateCardRequestException;
import com.handigital.talenthiring.offerservice.exception.InvalidRateCardTransitionException;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Every rate-card rule in one place, ported from legacy
 * {@code domain/rate_cards.py}. The form reads the same rules from
 * {@code GET /api/v1/rate-cards/card-rules}, so the two cannot drift.
 *
 * <p>A freelancer's card and a payroll hire's card are different commercial
 * documents. A freelancer is paid per unit of time actually worked, invoiced
 * through the Freelancer Portal against approved hours, so every time-based
 * basis needs a billable-hours cap. A payroll hire is paid a salary that HRMS
 * runs regardless of hours, so there is no cap and no hourly basis. The
 * category is derived from the employment type, never stored, so a card's shape
 * and the hire's destination system cannot disagree.
 */
public final class RateCardRules {

    public static final String FREELANCE = "freelance";
    public static final String PAYROLL = "payroll";

    private static final List<BillingType> FREELANCE_BASES =
            List.of(BillingType.HOURLY, BillingType.DAILY, BillingType.WEEKLY, BillingType.FIXED);
    // No hourly basis on payroll; MONTHLY is a salary, FIXED a whole-engagement total.
    private static final List<BillingType> PAYROLL_BASES = List.of(BillingType.MONTHLY, BillingType.FIXED);

    /** Time-based bases: a freelance card on one of these must carry max_hours. */
    private static final Set<BillingType> CAP_REQUIRED =
            EnumSet.of(BillingType.HOURLY, BillingType.DAILY, BillingType.WEEKLY, BillingType.MONTHLY);

    /** The only basis the Freelancer Portal can turn into an invoice by itself. */
    public static final Set<BillingType> AUTO_INVOICEABLE = EnumSet.of(BillingType.HOURLY);

    /** States in which staff may still change the terms. */
    public static final Set<RateCardStatus> EDITABLE = EnumSet.of(RateCardStatus.DRAFT, RateCardStatus.REVISION_REQUESTED);

    /** Cards that occupy an offer's single slot (matches uq_rate_cards_tenant_offer_live). */
    public static final Set<RateCardStatus> LIVE = EnumSet.of(
            RateCardStatus.DRAFT, RateCardStatus.SENT, RateCardStatus.REVISION_REQUESTED, RateCardStatus.ACCEPTED);

    /**
     * Cards still being negotiated, at most one per candidate (matches
     * uq_rate_cards_tenant_candidate_negotiating). ACCEPTED is left out so a
     * candidate re-hired under a new offer can be given a new card.
     */
    public static final Set<RateCardStatus> NEGOTIATING = EnumSet.of(
            RateCardStatus.DRAFT, RateCardStatus.SENT, RateCardStatus.REVISION_REQUESTED);

    private static final Map<RateCardStatus, Set<RateCardStatus>> TRANSITIONS = new EnumMap<>(RateCardStatus.class);

    static {
        TRANSITIONS.put(RateCardStatus.DRAFT, EnumSet.of(RateCardStatus.SENT, RateCardStatus.WITHDRAWN));
        TRANSITIONS.put(RateCardStatus.SENT,
                EnumSet.of(RateCardStatus.ACCEPTED, RateCardStatus.REVISION_REQUESTED, RateCardStatus.WITHDRAWN));
        // A revision is reissued as a new version, so the only way forward is SENT
        // again, never back to DRAFT: the candidate has already seen a card.
        TRANSITIONS.put(RateCardStatus.REVISION_REQUESTED, EnumSet.of(RateCardStatus.SENT, RateCardStatus.WITHDRAWN));
        TRANSITIONS.put(RateCardStatus.ACCEPTED, EnumSet.noneOf(RateCardStatus.class));
        TRANSITIONS.put(RateCardStatus.WITHDRAWN, EnumSet.noneOf(RateCardStatus.class));
    }

    private RateCardRules() {
    }

    public static String category(EmploymentType employmentType) {
        return employmentType == EmploymentType.FREELANCER ? FREELANCE : PAYROLL;
    }

    /** A requisition's commercial step after selection: a salaried Offer. */
    public static final String OFFER_TRACK = "OFFER";
    /** A requisition's commercial step after selection: a Rate Card instead of an Offer (P0 decision D3). */
    public static final String RATE_CARD_TRACK = "RATE_CARD";

    /**
     * Which commercial workflow a requisition of this type follows. Only
     * FREELANCER takes the Rate Card track; TEMPORARY stays on the Offer track
     * (P0 decisions D1–D3). Informational in P0: the routing it describes is
     * enforced by offer.offers.freelancer-requires-rate-card.
     */
    public static String commercialTrack(EmploymentType employmentType) {
        return employmentType == EmploymentType.FREELANCER ? RATE_CARD_TRACK : OFFER_TRACK;
    }

    /**
     * Whether a salaried Offer can be created today for a requisition of this
     * type. Availability, kept apart from {@link #commercialTrack}, which is the
     * intended business track and never changes with configuration: with the
     * P0 guard off (the default) every type, FREELANCER included, still takes
     * an Offer.
     */
    public static boolean offerAvailable(EmploymentType employmentType, boolean freelancerRequiresRateCard) {
        return !(freelancerRequiresRateCard && employmentType == EmploymentType.FREELANCER);
    }

    public static List<BillingType> billingTypesFor(EmploymentType employmentType) {
        return FREELANCE.equals(category(employmentType)) ? FREELANCE_BASES : PAYROLL_BASES;
    }

    public static boolean requiresMaxHours(BillingType billingType, EmploymentType employmentType) {
        return FREELANCE.equals(category(employmentType)) && CAP_REQUIRED.contains(billingType);
    }

    /** Bases for which a freelance card needs a cap, sorted by name (legacy card-rules order). */
    public static List<BillingType> capRequiredFor() {
        return CAP_REQUIRED.stream().sorted((a, b) -> a.name().compareTo(b.name())).toList();
    }

    public static boolean isEditable(RateCardStatus status) {
        return EDITABLE.contains(status);
    }

    public static boolean canTransition(RateCardStatus from, RateCardStatus to) {
        return TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    public static void requireTransition(RateCardStatus from, RateCardStatus to) {
        if (!canTransition(from, to)) {
            throw new InvalidRateCardTransitionException(
                    "A rate card in status " + from + " cannot be moved to " + to + ".");
        }
    }

    /**
     * Checks the terms as one set, as the legacy schema validator did: the basis
     * must be legal for the employment type, max_hours is required exactly when
     * the basis is time-based on a freelance card, and the period is ordered.
     */
    public static void validateTerms(EmploymentType employmentType, BillingType billingType, Integer maxHours,
                                     LocalDate startDate, LocalDate endDate) {
        if (startDate != null && endDate != null && endDate.isBefore(startDate)) {
            throw new InvalidRateCardRequestException("endDate cannot be earlier than startDate.");
        }
        List<BillingType> allowed = billingTypesFor(employmentType);
        if (!allowed.contains(billingType)) {
            throw new InvalidRateCardRequestException(billingType + " billing is not available for a "
                    + employmentType + " rate card. Valid for this employment type: " + names(allowed) + ".");
        }
        boolean capRequired = requiresMaxHours(billingType, employmentType);
        if (capRequired && maxHours == null) {
            throw new InvalidRateCardRequestException("maxHours is required for " + billingType + " billing.");
        }
        if (!capRequired && maxHours != null) {
            throw new InvalidRateCardRequestException("maxHours does not apply to "
                    + (billingType == BillingType.FIXED ? "FIXED billing." : category(employmentType) + " billing."));
        }
    }

    public static BillingType parseBillingType(String value) {
        if (value == null || value.isBlank()) {
            throw new InvalidRateCardRequestException("billingType is required");
        }
        try {
            return BillingType.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new InvalidRateCardRequestException("billingType must be one of " + names(List.of(BillingType.values())));
        }
    }

    public static EmploymentType parseEmploymentType(String value) {
        try {
            return EmploymentType.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new InvalidRateCardRequestException("employmentType must be one of "
                    + Arrays.stream(EmploymentType.values()).map(Enum::name).collect(Collectors.joining(", ")));
        }
    }

    public static RateCardStatus parseStatus(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return RateCardStatus.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new InvalidRateCardRequestException("status must be one of "
                    + Arrays.stream(RateCardStatus.values()).map(Enum::name).collect(Collectors.joining(", ")));
        }
    }

    private static String names(List<BillingType> types) {
        return types.stream().map(Enum::name).collect(Collectors.joining(", "));
    }
}
