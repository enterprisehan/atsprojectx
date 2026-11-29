package com.handigital.talenthiring.offerservice.repository;

import com.handigital.talenthiring.offerservice.entity.RateCardEvent;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.UUID;

/** Append-only: events are saved and read, never updated or deleted. */
public interface RateCardEventRepository extends Repository<RateCardEvent, UUID> {

    RateCardEvent save(RateCardEvent event);

    List<RateCardEvent> findAllByTenantIdAndRateCardIdOrderByCreatedAtAsc(String tenantId, UUID rateCardId);
}
