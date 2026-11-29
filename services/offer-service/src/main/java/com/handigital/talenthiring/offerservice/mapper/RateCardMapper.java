package com.handigital.talenthiring.offerservice.mapper;

import com.handigital.talenthiring.offerservice.dto.RateCardResponse;
import com.handigital.talenthiring.offerservice.entity.RateCard;
import com.handigital.talenthiring.offerservice.entity.RateCardStatus;
import com.handigital.talenthiring.offerservice.service.RateCardRules;
import org.springframework.stereotype.Component;

@Component
public class RateCardMapper {

    public RateCardResponse toResponse(RateCard card) {
        return new RateCardResponse(
                card.getId(),
                card.getOfferId(),
                card.getApplicationId(),
                card.getCandidateId(),
                card.getJobId(),
                card.getRole(),
                card.getProject(),
                card.getEmploymentType(),
                RateCardRules.category(card.getEmploymentType()),
                card.getBillingType(),
                card.getCurrency(),
                card.getRate(),
                card.getStartDate(),
                card.getEndDate(),
                card.getMaxHours(),
                card.getNotes(),
                card.getStatus(),
                card.getVersion(),
                card.getStatus() == RateCardStatus.ACCEPTED,
                card.getCreatedByUserId(),
                card.getCreatedByName(),
                card.getSentAt(),
                card.getAcceptedAt(),
                card.getRevisionNotes(),
                card.getWithdrawnReason(),
                card.getSupersededAt(),
                card.getCreatedAt(),
                card.getUpdatedAt()
        );
    }
}
