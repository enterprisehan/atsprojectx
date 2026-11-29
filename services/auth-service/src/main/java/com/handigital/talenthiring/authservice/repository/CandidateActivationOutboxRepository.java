package com.handigital.talenthiring.authservice.repository;

import com.handigital.talenthiring.authservice.entity.CandidateActivationOutboxEvent;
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
 * Written in the provisioning transaction; read by the activation relay. The
 * relay's two lookups are by event ID only — internal, never reachable from a
 * request — the same convention as offer-service's notification outbox.
 */
public interface CandidateActivationOutboxRepository extends Repository<CandidateActivationOutboxEvent, UUID> {

    /** Flushes so the one-per-token unique key is checked inside the provisioning transaction. */
    CandidateActivationOutboxEvent saveAndFlush(CandidateActivationOutboxEvent event);

    List<CandidateActivationOutboxEvent> findByTenantIdAndUserIdOrderByCreatedAtAsc(String tenantId, Integer userId);

    Optional<CandidateActivationOutboxEvent> findById(UUID id);

    /** The relay's re-read of a claimed event, under a row lock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from CandidateActivationOutboxEvent e where e.id = :id")
    Optional<CandidateActivationOutboxEvent> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Locks up to {@code limit} due PENDING events, oldest first, skipping rows
     * another relay instance already holds. Must be called inside a
     * transaction. Native because JPQL has no SKIP LOCKED.
     */
    @Query(value = """
            select * from candidate_activation_outbox
            where status = 'PENDING' and next_attempt_at <= :now
            order by created_at, id
            limit :limit
            for update skip locked
            """, nativeQuery = true)
    List<CandidateActivationOutboxEvent> lockDuePending(@Param("now") OffsetDateTime now, @Param("limit") int limit);
}
