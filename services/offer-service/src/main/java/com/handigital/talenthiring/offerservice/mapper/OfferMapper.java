package com.handigital.talenthiring.offerservice.mapper;

import com.handigital.talenthiring.offerservice.dto.OfferResponse;
import com.handigital.talenthiring.offerservice.entity.Offer;
import org.springframework.stereotype.Component;

@Component
public class OfferMapper {

    public OfferResponse toResponse(Offer offer) {
        return new OfferResponse(
                offer.getId(),
                offer.getApplicationId(),
                offer.getCandidateId(),
                offer.getJobId(),
                offer.getCreatorUserId(),
                offer.getCreatedByName(),
                offer.getCandidateName(),
                offer.getJobTitle(),
                offer.getEmploymentType(),
                offer.getSalary(),
                offer.getCurrency(),
                offer.getStatus(),
                offer.getExpiresAt(),
                offer.getAcceptedAt(),
                offer.getDeclinedAt(),
                offer.getDeclineReason(),
                offer.getWithdrawnAt(),
                offer.getCreatedAt(),
                offer.getUpdatedAt()
        );
    }
}
