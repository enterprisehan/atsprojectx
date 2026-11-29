package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.client.JobSummary;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.exception.EmploymentTypeMismatchException;
import com.handigital.talenthiring.offerservice.exception.RateCardTrackRequiredException;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The offer's employment type against the job's, for every pair, with the P0
 * guard (offer.offers.freelancer-requires-rate-card) off and on.
 */
class OfferEmploymentTypeGuardTest {

    private static JobSummary job(EmploymentType type) {
        return new JobSummary(UUID.randomUUID(), "tenant-a", "Backend Engineer", type.name(), "ACTIVE");
    }

    @Test
    void guardOff_matchingTypesAreAccepted_includingTemporaryAndFreelancer() {
        for (EmploymentType type : EmploymentType.values()) {
            assertEquals(type, OfferService.resolveEmploymentType(type, job(type), false), type.name());
        }
    }

    @Test
    void guardOff_freelancerMayBeChosenOnAnyJob_batch2Rule() {
        for (EmploymentType jobType : EmploymentType.values()) {
            assertEquals(EmploymentType.FREELANCER,
                    OfferService.resolveEmploymentType(EmploymentType.FREELANCER, job(jobType), false), jobType.name());
        }
    }

    @Test
    void guardOff_anyOtherMismatchIsRejected() {
        for (EmploymentType requested : EmploymentType.values()) {
            for (EmploymentType jobType : EmploymentType.values()) {
                if (requested == jobType || requested == EmploymentType.FREELANCER) {
                    continue;
                }
                assertThrows(EmploymentTypeMismatchException.class,
                        () -> OfferService.resolveEmploymentType(requested, job(jobType), false),
                        requested + " on a " + jobType + " job");
            }
        }
    }

    @Test
    void guardOff_temporaryIsNotFreelancer() {
        assertThrows(EmploymentTypeMismatchException.class,
                () -> OfferService.resolveEmploymentType(EmploymentType.TEMPORARY, job(EmploymentType.FREELANCER), false));
    }

    @Test
    void guardOn_aFreelancerJobTakesNoOffer_whateverIsRequested() {
        for (EmploymentType requested : EmploymentType.values()) {
            assertThrows(RateCardTrackRequiredException.class,
                    () -> OfferService.resolveEmploymentType(requested, job(EmploymentType.FREELANCER), true),
                    requested.name());
        }
    }

    @Test
    void guardOn_freelancerIsRejectedOnEveryOtherJob_includingTemporary() {
        for (EmploymentType jobType : EmploymentType.values()) {
            if (jobType == EmploymentType.FREELANCER) {
                continue;
            }
            assertThrows(EmploymentTypeMismatchException.class,
                    () -> OfferService.resolveEmploymentType(EmploymentType.FREELANCER, job(jobType), true),
                    jobType.name());
        }
    }

    @Test
    void mismatchMessage_offersFreelancerOnlyWhileTheGuardIsOff() {
        EmploymentTypeMismatchException off = assertThrows(EmploymentTypeMismatchException.class,
                () -> OfferService.resolveEmploymentType(EmploymentType.FULL_TIME, job(EmploymentType.CONTRACT), false));
        EmploymentTypeMismatchException on = assertThrows(EmploymentTypeMismatchException.class,
                () -> OfferService.resolveEmploymentType(EmploymentType.FULL_TIME, job(EmploymentType.CONTRACT), true));

        assertTrue(off.getMessage().endsWith("Use the job's type, or FREELANCER."), off.getMessage());
        assertTrue(on.getMessage().endsWith("Use the job's type."), on.getMessage());
    }

    @Test
    void guardOn_matchingNonFreelancerTypesAreUnchanged() {
        for (EmploymentType type : EmploymentType.values()) {
            if (type == EmploymentType.FREELANCER) {
                continue;
            }
            assertEquals(type, OfferService.resolveEmploymentType(type, job(type), true), type.name());
        }
    }
}
