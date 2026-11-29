package com.handigital.talenthiring.applicationservice.repository;

import com.handigital.talenthiring.applicationservice.entity.Application;
import org.springframework.data.jpa.repository.JpaRepository;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApplicationRepository extends JpaRepository<Application, UUID> {

    /**
     * A "duplicate" is a second Application row for the same
     * (tenant, candidate, job) triple while an earlier, live
     * (isDuplicate = false) row already exists. Only live rows count here —
     * a row already flagged isDuplicate = true is historical and must not
     * block or be counted as the blocker for a new application. Backed by
     * the partial unique index in V7 as the DB-level guarantee against races.
     */
    boolean existsByCandidateIdAndJobIdAndTenantIdAndDuplicateFalse(
            Integer candidateId,
            UUID jobId,
            String tenantId
    );

    Optional<Application> findByCandidateIdAndJobIdAndTenantId(
            Integer candidateId,
            UUID jobId,
            String tenantId
    );

    Optional<Application> findByIdAndTenantId(
            UUID id,
            String tenantId
    );

    /**
     * Same tenant-scoped lookup with a row lock (SELECT ... FOR UPDATE), so a
     * decision taken on the current status cannot race another writer.
     * Must be called inside a transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Application a where a.id = :id and a.tenantId = :tenantId")
    Optional<Application> findByIdAndTenantIdForUpdate(
            @Param("id") UUID id,
            @Param("tenantId") String tenantId
    );

    List<Application> findAllByTenantId(
            String tenantId
    );

    List<Application> findAllByTenantIdOrderByUpdatedAtDescCreatedAtDesc(
            String tenantId
    );

    /**
     * Records the resume document-service stored for this application — only
     * if the application still exists in that tenant and has no resume yet
     * (or already this one: a recovered retry). Must run inside a transaction.
     *
     * @return 1 when recorded, 0 when the application is gone, in another
     *         tenant, or already holds a different resume
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Application a
            set a.resumeDocumentId = :documentId, a.resumePresent = true, a.updatedAt = :now
            where a.id = :id and a.tenantId = :tenantId
              and (a.resumeDocumentId is null or a.resumeDocumentId = :documentId)
            """)
    int attachUploadedResume(@Param("id") UUID id,
                             @Param("tenantId") String tenantId,
                             @Param("documentId") UUID documentId,
                             @Param("now") OffsetDateTime now);

    /**
     * Returns applications in the authenticated tenant having the requested
     * pipeline status.
     *
     * Application Service is the authoritative owner of pipeline status.
     */
    List<Application> findAllByTenantIdAndStatus(
            String tenantId,
            String status
    );

    List<Application> findAllByTenantIdAndStatusOrderByUpdatedAtDescCreatedAtDesc(
            String tenantId,
            String status
    );

    /**
     * Returns applications in the authenticated tenant for the requested job.
     *
     * Job ownership remains with Job Service; Application Service only stores
     * the scalar jobId reference.
     */
    List<Application> findAllByTenantIdAndJobId(
            String tenantId,
            UUID jobId
    );

    List<Application> findAllByTenantIdAndJobIdOrderByUpdatedAtDescCreatedAtDesc(
            String tenantId,
            UUID jobId
    );

    /**
     * Returns applications in the authenticated tenant for a candidate.
     */
    List<Application> findAllByTenantIdAndCandidateId(
            String tenantId,
            Integer candidateId
    );

    List<Application> findAllByTenantIdAndCandidateIdOrderByUpdatedAtDescCreatedAtDesc(
            String tenantId,
            Integer candidateId
    );

    /**
     * Returns all applications for a batch of candidate IDs in the
     * authenticated tenant.
     *
     * This is intentionally a batch query so consumers do not need to issue
     * one Application Service/database lookup per candidate.
     *
     * A candidate may have multiple applications, potentially for different
     * jobs, so this method returns all matching Application rows rather than
     * assuming a one-to-one candidate-to-application relationship.
     */
    List<Application> findAllByTenantIdAndCandidateIdIn(
            String tenantId,
            List<Integer> candidateIds
    );

    List<Application> findAllByTenantIdAndCandidateIdInOrderByUpdatedAtDescCreatedAtDesc(
            String tenantId,
            List<Integer> candidateIds
    );

    /**
     * Returns the applications with the given IDs in the authenticated tenant.
     *
     * IDs belonging to another tenant are simply not returned, so a bulk
     * caller reports them as not found rather than acting on them.
     */
    List<Application> findAllByTenantIdAndIdIn(
            String tenantId,
            List<UUID> ids
    );

    /**
     * Applications in the authenticated tenant whose status is any of
     * {@code statuses} — the base set a work queue is drawn from before any
     * role scope is applied.
     */
    List<Application> findAllByTenantIdAndStatusIn(
            String tenantId,
            Collection<String> statuses
    );

    /**
     * Application counts per (job, status) in the authenticated tenant — one
     * grouped query backing the requirements report, so no application rows
     * are loaded to count them.
     */
    @Query("""
            select a.jobId as jobId, a.status as status, count(a) as count
            from Application a
            where a.tenantId = :tenantId
            group by a.jobId, a.status
            """)
    List<JobStatusCount> countByJobAndStatus(@Param("tenantId") String tenantId);

    List<Application> findAllByTenantIdAndRecruiter(String tenantId, String recruiter);

    List<Application> findAllByTenantIdAndRecruiterOrderByUpdatedAtDescCreatedAtDesc(String tenantId, String recruiter);

    List<Application> findAllByTenantIdAndRecruiterUserId(String tenantId, Integer recruiterUserId);

    List<Application> findAllByTenantIdAndRecruiterUserIdOrderByUpdatedAtDescCreatedAtDesc(String tenantId, Integer recruiterUserId);

    interface JobStatusCount {
        UUID getJobId();

        String getStatus();

        Long getCount();
    }
}