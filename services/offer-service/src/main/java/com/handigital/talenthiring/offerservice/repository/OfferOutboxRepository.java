package com.handigital.talenthiring.offerservice.repository;

import com.handigital.talenthiring.offerservice.entity.OfferOutboxEvent;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Narrow repository for the offer outbox, like OfferRepository: no unscoped
 * findAll or delete is exposed.
 */
public interface OfferOutboxRepository extends Repository<OfferOutboxEvent, UUID> {

    /** Flushes so a constraint violation surfaces inside the offer's transaction. */
    OfferOutboxEvent saveAndFlush(OfferOutboxEvent event);

    /** One event, row-locked, for recording a delivery result. Must be called inside a transaction. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from OfferOutboxEvent e where e.id = :id")
    Optional<OfferOutboxEvent> findByIdForUpdate(@Param("id") UUID id);

    /**
     * For the relay (a later step): locks up to {@code limit} due PENDING
     * events, oldest first, skipping rows another relay instance already
     * holds. Must be called inside a transaction. Native because JPQL has no
     * SKIP LOCKED.
     */
    default List<OfferOutboxEvent> lockDuePending(OffsetDateTime now, int limit) {
        return lockDuePending(now, limit, true);
    }

    /**
     * As above, delivering each application's events in order (Batch 3): a row
     * is not due while an older PENDING row of the same application exists —
     * in flight, in retry back-off or held back — so a RateCardAccepted never
     * overtakes its RateCardSent. Other applications are not held up.
     * {@code includeRateCardEvents = false} leaves rate-card rows PENDING and
     * untouched (the rollback switch); they still hold back later rows of
     * their own application.
     *
     * "Older" is {@code seq}, assigned by V10's insert trigger under a
     * per-application advisory lock, so it follows commit order and never the
     * application clock that stamps created_at.
     */
    @Query(value = """
            select e.* from offer_outbox e
            where e.status = 'PENDING' and e.next_attempt_at <= :now
              and (:includeRateCardEvents or e.event_type not in ('RateCardSent', 'RateCardAccepted'))
              and not exists (
                  select 1 from offer_outbox older
                  where older.application_id = e.application_id
                    and older.status = 'PENDING'
                    and older.seq < e.seq)
            order by e.seq
            limit :limit
            for update of e skip locked
            """, nativeQuery = true)
    List<OfferOutboxEvent> lockDuePending(@Param("now") OffsetDateTime now, @Param("limit") int limit,
                                          @Param("includeRateCardEvents") boolean includeRateCardEvents);

    /**
     * Inserts the event unless the offer already has one of this type
     * (uq_offer_outbox_offer_event_type), without failing the transaction.
     * Used for RateCardSent, written only for the first send under an offer.
     *
     * @return 1 if inserted, 0 if the offer already had this event
     */
    default int insertIfAbsent(OfferOutboxEvent event) {
        if (event.getOfferId() == null) {
            // A freelancer card raised on the application: once per application, as
            // the application only moves to RATE_CARD_SENT once.
            return insertIfAbsentForApplication(event.getId(), event.getTenantId(), event.getApplicationId(),
                    event.getRateCardId(), event.getCardVersion(), event.getEventType(), event.getEventVersion(),
                    event.getPayload(), event.getCreatedAt());
        }
        return insertIfAbsent(event.getId(), event.getTenantId(), event.getOfferId(), event.getApplicationId(),
                event.getRateCardId(), event.getCardVersion(), event.getEventType(), event.getEventVersion(),
                event.getPayload(), event.getCreatedAt());
    }

    /** rate_card_id / card_version tie a rate-card event to its rate_card_versions row (V12). */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into offer_outbox (id, tenant_id, offer_id, application_id, rate_card_id, card_version,
                                      event_type, event_version, payload, status, attempts, next_attempt_at,
                                      created_at)
            values (:id, :tenantId, :offerId, :applicationId, :rateCardId, :cardVersion, :eventType, :eventVersion,
                    cast(:payload as jsonb), 'PENDING', 0, :createdAt, :createdAt)
            on conflict on constraint uq_offer_outbox_offer_event_type do nothing
            """, nativeQuery = true)
    int insertIfAbsent(@Param("id") UUID id, @Param("tenantId") String tenantId, @Param("offerId") UUID offerId,
                       @Param("applicationId") UUID applicationId, @Param("rateCardId") UUID rateCardId,
                       @Param("cardVersion") Integer cardVersion, @Param("eventType") String eventType,
                       @Param("eventVersion") int eventVersion, @Param("payload") String payload,
                       @Param("createdAt") OffsetDateTime createdAt);

    /**
     * As {@link #insertIfAbsent(OfferOutboxEvent)} for an event with no offer:
     * skipped when the application already has an offer-less event of this type.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into offer_outbox (id, tenant_id, offer_id, application_id, rate_card_id, card_version,
                                      event_type, event_version, payload, status, attempts, next_attempt_at,
                                      created_at)
            select :id, :tenantId, null, :applicationId, :rateCardId, :cardVersion, :eventType, :eventVersion,
                   cast(:payload as jsonb), 'PENDING', 0, :createdAt, :createdAt
            where not exists (
                select 1 from offer_outbox existing
                where existing.tenant_id = :tenantId and existing.application_id = :applicationId
                  and existing.event_type = :eventType and existing.offer_id is null)
            on conflict do nothing
            """, nativeQuery = true)
    int insertIfAbsentForApplication(@Param("id") UUID id, @Param("tenantId") String tenantId,
                                     @Param("applicationId") UUID applicationId,
                                     @Param("rateCardId") UUID rateCardId, @Param("cardVersion") Integer cardVersion,
                                     @Param("eventType") String eventType, @Param("eventVersion") int eventVersion,
                                     @Param("payload") String payload, @Param("createdAt") OffsetDateTime createdAt);
}
