package com.handigital.talenthiring.interviewservice.repository;

import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Every read is tenant scoped. This extends the bare {@link Repository} rather
 * than JpaRepository on purpose, so no unscoped findById/findAll/delete is
 * exposed — interviews are soft-cancelled, never hard-deleted.
 */
public interface InterviewRepository extends Repository<Interview, UUID> {

    Interview save(Interview interview);

    /** Flushes so @PreUpdate timestamps and DB constraint violations surface inside the request. */
    Interview saveAndFlush(Interview interview);

    /**
     * The list endpoint's query: always tenant scoped, optional filters (null =
     * not filtered), and — unless {@code tenantWide} — only interviews the
     * caller created or is an attendee of: by stored user ID, or by email only
     * for an attendee row with no user ID (InterviewAttendee.matches).
     */
    @Query("""
            select i from Interview i
            where i.tenantId = :tenantId
              and (:applicationId is null or i.applicationId = :applicationId)
              and (:candidateId is null or i.candidateId = :candidateId)
              and (:jobId is null or i.jobId = :jobId)
              and (:status is null or i.status = :status)
              and (:tenantWide = true
                   or i.creatorUserId = :userId
                   or exists (select 1 from InterviewAttendee a
                              where a.interview = i and a.tenantId = :tenantId
                                and (a.userId = :userId
                                     or (a.userId is null
                                         and :callerEmail is not null
                                         and lower(a.email) = :callerEmail))))
            """)
    Page<Interview> search(
            @Param("tenantId") String tenantId,
            @Param("applicationId") UUID applicationId,
            @Param("candidateId") Integer candidateId,
            @Param("jobId") UUID jobId,
            @Param("status") InterviewStatus status,
            @Param("tenantWide") boolean tenantWide,
            @Param("userId") Integer userId,
            @Param("callerEmail") String callerEmail,
            Pageable pageable
    );

    default Page<Interview> search(
            String tenantId,
            UUID applicationId,
            Integer candidateId,
            UUID jobId,
            InterviewStatus status,
            boolean tenantWide,
            Integer userId,
            Pageable pageable
    ) {
        return search(tenantId, applicationId, candidateId, jobId, status, tenantWide, userId, null, pageable);
    }

    Optional<Interview> findByIdAndTenantId(
            UUID id,
            String tenantId
    );

    /**
     * Closes the panel if it is still open, holding the row lock until the
     * transaction ends. Native, so that it leaves updated_at alone: closing a panel
     * is not an edit to the interview. Must be called inside a transaction.
     *
     * @return 1 if this call closed it, 0 if it was already closed
     */
    @Modifying
    @Query(value = """
            update interviews set panel_closed_at = :now
            where id = :id and tenant_id = :tenantId and panel_closed_at is null
            """, nativeQuery = true)
    int closePanelIfOpen(@Param("id") UUID id, @Param("tenantId") String tenantId, @Param("now") OffsetDateTime now);

    List<Interview> findAllByTenantIdOrderByScheduledAtAsc(
            String tenantId
    );

    List<Interview> findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(
            String tenantId,
            UUID applicationId
    );

    List<Interview> findAllByTenantIdAndCandidateIdOrderByScheduledAtAsc(
            String tenantId,
            Integer candidateId
    );

    List<Interview> findAllByTenantIdAndJobIdOrderByScheduledAtAsc(
            String tenantId,
            UUID jobId
    );

    List<Interview> findAllByTenantIdAndCreatorUserIdOrderByScheduledAtAsc(
            String tenantId,
            Integer creatorUserId
    );
}
