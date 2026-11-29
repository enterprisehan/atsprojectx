package com.handigital.talenthiring.applicationservice.dto;

import com.handigital.talenthiring.applicationservice.service.ApplicationStatus;

/**
 * Answer to Offer Service's offer-outcome delivery. Returned bare (no
 * ApiResponse envelope), like this service's other non-staff endpoints.
 * {@code applied} — this call changed the application; {@code alreadyApplied}
 * — it already held this outcome, nothing changed (safe repeat delivery).
 */
public record OfferOutcomeResponse(boolean applied, boolean alreadyApplied, ApplicationStatus applicationStatus) {

    public static OfferOutcomeResponse applied(ApplicationStatus status) {
        return new OfferOutcomeResponse(true, false, status);
    }

    public static OfferOutcomeResponse alreadyApplied(ApplicationStatus status) {
        return new OfferOutcomeResponse(false, true, status);
    }
}
