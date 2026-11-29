package com.handigital.talenthiring.offerservice.repository;

import com.handigital.talenthiring.offerservice.entity.OfferNotificationOutboxEvent;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Written in the offer-creation transaction; read by the notification relay.
 * Tenant-scoped reads for application code; the relay's two lookups are by
 * event ID only — internal, never reachable from a request — exactly as for
 * offer_outbox.
 */
public interface OfferNotificationOutboxRepository extends Repository<OfferNotificationOutboxEvent, UUID> {

    /** Flushes so the unique key is checked inside the offer-creation transaction. */
    OfferNotificationOutboxEvent saveAndFlush(OfferNotificationOutboxEvent event);

    List<OfferNotificationOutboxEvent> findByTenantIdAndOfferId(String tenantId, UUID offerId);

    /** The relay's re-read of a claimed event, under a row lock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from OfferNotificationOutboxEvent e where e.id = :id")
    Optional<OfferNotificationOutboxEvent> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Locks up to {@code limit} due PENDING notification events, oldest first,
     * skipping rows another relay instance already holds. Must be called
     * inside a transaction. Native because JPQL has no SKIP LOCKED.
     */
    @Query(value = """
            select * from offer_notification_outbox
            where status = 'PENDING' and next_attempt_at <= :now
            order by created_at, id
            limit :limit
            for update skip locked
            """, nativeQuery = true)
    List<OfferNotificationOutboxEvent> lockDuePending(@Param("now") OffsetDateTime now, @Param("limit") int limit);
}
