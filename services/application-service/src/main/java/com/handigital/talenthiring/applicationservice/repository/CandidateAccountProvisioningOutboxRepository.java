package com.handigital.talenthiring.applicationservice.repository;

import com.handigital.talenthiring.applicationservice.entity.CandidateAccountProvisioningEvent;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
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
 * The candidate-account provisioning outbox (V10). Written inside the
 * status-change transaction; read by the relay (by event ID — internal only)
 * and by the tenant-scoped operator view.
 */
public interface CandidateAccountProvisioningOutboxRepository
        extends Repository<CandidateAccountProvisioningEvent, UUID> {

    /**
     * Queues provisioning for an application inside the caller's transaction.
     * One row per application: an existing PENDING or DELIVERED row is left
     * alone; a FAILED one is re-armed (PENDING, attempts reset, same event ID).
     * Native so a repeat trigger never raises a unique-key error that would
     * abort the status change's transaction.
     *
     * @return 1 when a row was inserted or re-armed, 0 when nothing changed
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into candidate_account_provisioning_outbox
                (id, tenant_id, application_id, candidate_id, event_type, event_version, trigger_status,
                 status, attempts, next_attempt_at, created_at, updated_at)
            values (:id, :tenantId, :applicationId, :candidateId, :eventType, :eventVersion, :triggerStatus,
                    'PENDING', 0, :now, :now, :now)
            on conflict (application_id) do update
                set status = 'PENDING', attempts = 0, next_attempt_at = excluded.next_attempt_at,
                    last_error = null, trigger_status = excluded.trigger_status, updated_at = excluded.updated_at
                where candidate_account_provisioning_outbox.status = 'FAILED'
            """, nativeQuery = true)
    int enqueue(@Param("id") UUID id,
                @Param("tenantId") String tenantId,
                @Param("applicationId") UUID applicationId,
                @Param("candidateId") Integer candidateId,
                @Param("eventType") String eventType,
                @Param("eventVersion") int eventVersion,
                @Param("triggerStatus") String triggerStatus,
                @Param("now") OffsetDateTime now);

    Optional<CandidateAccountProvisioningEvent> findById(UUID id);

    Optional<CandidateAccountProvisioningEvent> findByTenantIdAndApplicationId(String tenantId, UUID applicationId);

    List<CandidateAccountProvisioningEvent> findByTenantIdOrderByUpdatedAtDesc(String tenantId, Pageable pageable);

    List<CandidateAccountProvisioningEvent> findByTenantIdAndStatusOrderByUpdatedAtDesc(
            String tenantId, CandidateAccountProvisioningEvent.Status status, Pageable pageable);

    /** The relay's re-read of a claimed event, under a row lock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from CandidateAccountProvisioningEvent e where e.id = :id")
    Optional<CandidateAccountProvisioningEvent> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Locks up to {@code limit} due PENDING events, oldest first, skipping rows
     * another relay instance holds. Must run inside a transaction.
     */
    @Query(value = """
            select * from candidate_account_provisioning_outbox
            where status = 'PENDING' and next_attempt_at <= :now
            order by created_at, id
            limit :limit
            for update skip locked
            """, nativeQuery = true)
    List<CandidateAccountProvisioningEvent> lockDuePending(@Param("now") OffsetDateTime now, @Param("limit") int limit);
}
