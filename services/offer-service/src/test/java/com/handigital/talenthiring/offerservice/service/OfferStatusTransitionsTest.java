package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.exception.InvalidOfferTransitionException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OfferStatusTransitionsTest {

    @Test
    void onlyPendingCanMove_andOnlyToATerminalStatus() {
        for (OfferStatus from : OfferStatus.values()) {
            for (OfferStatus to : OfferStatus.values()) {
                boolean expected = from == OfferStatus.PENDING && to != OfferStatus.PENDING;
                assertEquals(expected, OfferStatusTransitions.isAllowed(from, to), from + " -> " + to);
            }
        }
    }

    @Test
    void require_throwsConflictForAnyOtherTransition() {
        assertDoesNotThrow(() -> OfferStatusTransitions.require(OfferStatus.PENDING, OfferStatus.WITHDRAWN));
        assertDoesNotThrow(() -> OfferStatusTransitions.require(OfferStatus.PENDING, OfferStatus.ACCEPTED));
        assertDoesNotThrow(() -> OfferStatusTransitions.require(OfferStatus.PENDING, OfferStatus.DECLINED));
        assertThrows(InvalidOfferTransitionException.class,
                () -> OfferStatusTransitions.require(OfferStatus.ACCEPTED, OfferStatus.WITHDRAWN));
        assertThrows(InvalidOfferTransitionException.class,
                () -> OfferStatusTransitions.require(OfferStatus.DECLINED, OfferStatus.ACCEPTED));
        assertThrows(InvalidOfferTransitionException.class,
                () -> OfferStatusTransitions.require(OfferStatus.WITHDRAWN, OfferStatus.DECLINED));
    }
}
