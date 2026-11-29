package com.handigital.talenthiring.interviewservice.repository;

import com.handigital.talenthiring.interviewservice.entity.InterviewOutboxEvent;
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
 * Narrow repository for the interview outbox, like InterviewRepository: no
 * unscoped findAll or delete is exposed.
 */
public interface InterviewOutboxRepository extends Repository<InterviewOutboxEvent, UUID> {

    /** One event, row-locked, for recording a delivery result. Must be called inside a transaction. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from InterviewOutboxEvent e where e.id = :id")
    Optional<InterviewOutboxEvent> findByIdForUpdate(@Param("id") UUID id);

    Optional<InterviewOutboxEvent> findByTenantIdAndInterviewId(String tenantId, UUID interviewId);

    /** As above, row-locked, for the retry endpoint. Must be called inside a transaction. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from InterviewOutboxEvent e where e.tenantId = :tenantId and e.interviewId = :interviewId")
    Optional<InterviewOutboxEvent> findByTenantIdAndInterviewIdForUpdate(@Param("tenantId") String tenantId,
                                                                         @Param("interviewId") UUID interviewId);

    void flush();

    /**
     * Locks up to {@code limit} due PENDING events that no worker has abandoned,
     * oldest first, skipping rows another worker holds. A row under an unexpired
     * claim, or backing off, is not due. Must be called inside a transaction. Native
     * because JPQL has no SKIP LOCKED.
     */
    @Query(value = """
            select e.* from interview_outbox e
            where e.status = 'PENDING' and e.next_attempt_at <= :now and e.claimed_at is null
            order by e.created_at, e.id
            limit :limit
            for update of e skip locked
            """, nativeQuery = true)
    List<InterviewOutboxEvent> lockDuePending(@Param("now") OffsetDateTime now, @Param("limit") int limit);

    /**
     * Locks the oldest suspect: a due PENDING event whose last claim expired with no
     * recorded result. Must be called inside a transaction.
     */
    @Query(value = """
            select e.* from interview_outbox e
            where e.status = 'PENDING' and e.next_attempt_at <= :now and e.claimed_at is not null
            order by e.created_at, e.id
            limit 1
            for update of e skip locked
            """, nativeQuery = true)
    Optional<InterviewOutboxEvent> lockDueSuspect(@Param("now") OffsetDateTime now);

    /**
     * Inserts the event unless the interview already has one of this type
     * (uq_interview_outbox_interview_event), without failing the transaction, so a
     * conflict can never roll back the feedback being saved alongside it.
     *
     * @return 1 if inserted, 0 if the interview already had this event
     */
    default int insertIfAbsent(InterviewOutboxEvent event) {
        return insertIfAbsent(event.getId(), event.getTenantId(), event.getInterviewId(), event.getApplicationId(),
                event.getEventType(), event.getEventVersion(), event.getPayload(), event.getCreatedAt());
    }

    @Modifying
    @Query(value = """
            insert into interview_outbox (id, tenant_id, interview_id, application_id, event_type, event_version,
                                          payload, status, attempts, next_attempt_at, created_at)
            values (:id, :tenantId, :interviewId, :applicationId, :eventType, :eventVersion, cast(:payload as jsonb),
                    'PENDING', 0, :createdAt, :createdAt)
            on conflict on constraint uq_interview_outbox_interview_event do nothing
            """, nativeQuery = true)
    int insertIfAbsent(@Param("id") UUID id, @Param("tenantId") String tenantId, @Param("interviewId") UUID interviewId,
                       @Param("applicationId") UUID applicationId, @Param("eventType") String eventType,
                       @Param("eventVersion") int eventVersion, @Param("payload") String payload,
                       @Param("createdAt") OffsetDateTime createdAt);
}
