package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.client.CandidateSummary;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.repository.OfferRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The database part of offer creation, in ONE transaction: the offer row and
 * its review-link notification (reference + outbox row) commit together or
 * not at all. OfferService makes its downstream HTTP calls before this, so no
 * connection is held across HTTP.
 */
@Component
public class OfferCreationTransaction {

    private final OfferRepository offerRepository;
    private final OfferReviewLinkNotifications reviewLinkNotifications;

    public OfferCreationTransaction(OfferRepository offerRepository,
            OfferReviewLinkNotifications reviewLinkNotifications) {
        this.offerRepository = offerRepository;
        this.reviewLinkNotifications = reviewLinkNotifications;
    }

    @Transactional
    public Offer persist(Offer offer, CandidateSummary candidate) {
        Offer saved = offerRepository.saveAndFlush(offer);
        reviewLinkNotifications.enqueue(saved, candidate);
        return saved;
    }
}
