package com.handigital.talenthiring.offerservice.repository;

import com.handigital.talenthiring.offerservice.entity.OfferReviewLinkRef;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tenant scoped, bare Repository: no unscoped findById/findAll/delete. */
public interface OfferReviewLinkRefRepository extends Repository<OfferReviewLinkRef, UUID> {

    OfferReviewLinkRef saveAndFlush(OfferReviewLinkRef ref);

    /** The lookup a future resolver uses: reference within the caller's tenant. */
    Optional<OfferReviewLinkRef> findByTenantIdAndLinkRef(String tenantId, String linkRef);

    List<OfferReviewLinkRef> findByTenantIdAndOfferId(String tenantId, UUID offerId);
}
