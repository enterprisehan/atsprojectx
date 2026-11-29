package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.exception.InvalidOfferTransitionException;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The offer state machine — the only place a status change is decided.
 * Clients never set a status directly.
 *
 * PENDING -> WITHDRAWN is the company's move (private API); PENDING ->
 * ACCEPTED / DECLINED is the candidate's (public offer link). ACCEPTED,
 * DECLINED and WITHDRAWN are terminal. Which caller may take which edge is
 * decided by the endpoint, not here.
 */
public final class OfferStatusTransitions {

    private static final Map<OfferStatus, Set<OfferStatus>> ALLOWED = new EnumMap<>(OfferStatus.class);

    static {
        ALLOWED.put(OfferStatus.PENDING, EnumSet.of(OfferStatus.WITHDRAWN, OfferStatus.ACCEPTED, OfferStatus.DECLINED));
        ALLOWED.put(OfferStatus.ACCEPTED, EnumSet.noneOf(OfferStatus.class));
        ALLOWED.put(OfferStatus.DECLINED, EnumSet.noneOf(OfferStatus.class));
        ALLOWED.put(OfferStatus.WITHDRAWN, EnumSet.noneOf(OfferStatus.class));
    }

    private OfferStatusTransitions() {
    }

    public static boolean isAllowed(OfferStatus from, OfferStatus to) {
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }

    public static void require(OfferStatus from, OfferStatus to) {
        if (!isAllowed(from, to)) {
            throw new InvalidOfferTransitionException(
                    "An offer in status " + from + " cannot be moved to " + to + ".");
        }
    }
}
