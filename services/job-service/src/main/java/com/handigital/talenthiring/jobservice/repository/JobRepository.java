package com.handigital.talenthiring.jobservice.repository;

import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.Job;
import com.handigital.talenthiring.jobservice.entity.JobStatus;
import com.handigital.talenthiring.jobservice.entity.WorkMode;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface JobRepository extends JpaRepository<Job, UUID> {

    Optional<Job> findByIdAndTenantId(UUID id, String tenantId);

    /**
     * Same tenant-scoped lookup with a pessimistic write lock, for every write
     * that reads the job first: concurrent edits and status changes are
     * serialised, so a stale copy can never write back an old status (e.g. an
     * edit silently undoing a close). Hibernate 7 on PostgreSQL issues this as
     * SELECT ... FOR NO KEY UPDATE: it conflicts with another such lock on the
     * same row, but not with the key-share locks taken by inserts into child
     * tables that reference the job. Must be called inside a
     * transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM Job j WHERE j.id = :id AND j.tenantId = :tenantId")
    Optional<Job> findByIdAndTenantIdForUpdate(@Param("id") UUID id, @Param("tenantId") String tenantId);

    // Requirements report: every job in the tenant, most recently updated first
    // (Python's JobRepository.list order), unpaged like the Python report.
    List<Job> findByTenantIdOrderByUpdatedAtDescIdAsc(String tenantId);

    @Query("""
            SELECT j FROM Job j
            WHERE j.tenantId = :tenantId
              AND (:status IS NULL OR j.status = :status)
              AND (:employmentType IS NULL OR j.employmentType = :employmentType)
              AND (:workMode IS NULL OR j.workMode = :workMode)
              AND (:department IS NULL OR j.department = :department)
              AND (:location IS NULL OR j.location = :location)
              AND (:recruiterUserId IS NULL OR EXISTS (
                    SELECT 1 FROM JobRecruiter jr
                    WHERE jr.jobId = j.id AND jr.recruiterUserId = :recruiterUserId
              ))
              AND (:hiringManagerUserId IS NULL OR j.hiringManagerUserId = :hiringManagerUserId)
              AND (:hiringLevel IS NULL OR (
                    (:hiringLevel = 'FRESHER'
                        AND j.minExperienceYears IS NOT NULL AND j.minExperienceYears = 0
                        AND j.maxExperienceYears IS NOT NULL AND j.maxExperienceYears <= 2)
                    OR (:hiringLevel = 'EXPERIENCED'
                        AND (j.minExperienceYears IS NULL OR j.minExperienceYears > 0
                             OR j.maxExperienceYears IS NULL OR j.maxExperienceYears > 2))
              ))
              AND (:openToYears IS NULL OR (
                    (j.minExperienceYears IS NULL OR j.minExperienceYears <= :openToYears)
                    AND (j.maxExperienceYears IS NULL OR j.maxExperienceYears >= :openToYears)
              ))
            """)
    Page<Job> search(
            @Param("tenantId") String tenantId,
            @Param("status") JobStatus status,
            @Param("employmentType") EmploymentType employmentType,
            @Param("workMode") WorkMode workMode,
            @Param("department") String department,
            @Param("location") String location,
            @Param("recruiterUserId") Integer recruiterUserId,
            @Param("hiringManagerUserId") Integer hiringManagerUserId,
            @Param("hiringLevel") String hiringLevel,
            @Param("openToYears") Double openToYears,
            Pageable pageable
    );
}
