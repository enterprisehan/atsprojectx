package com.handigital.talenthiring.applicationservice.dto;

import com.handigital.talenthiring.applicationservice.service.ApplicationStatus;

/**
 * Answer to Offer Service's hiring-outcome delivery, in the same shape as
 * OfferOutcomeResponse so the sender reads both alike. {@code applied} — this
 * call changed the application; {@code alreadyApplied} — nothing changed and
 * nothing will (a replay, or a milestone the application is already past).
 */
public record HiringOutcomeResponse(boolean applied, boolean alreadyApplied, ApplicationStatus applicationStatus) {

    public static HiringOutcomeResponse applied(ApplicationStatus status) {
        return new HiringOutcomeResponse(true, false, status);
    }

    public static HiringOutcomeResponse alreadyApplied(ApplicationStatus status) {
        return new HiringOutcomeResponse(false, true, status);
    }
}
