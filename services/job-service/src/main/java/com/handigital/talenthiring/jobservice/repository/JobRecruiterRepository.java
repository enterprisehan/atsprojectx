package com.handigital.talenthiring.jobservice.repository;

import com.handigital.talenthiring.jobservice.entity.JobRecruiter;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface JobRecruiterRepository extends JpaRepository<JobRecruiter, Long> {

    List<JobRecruiter> findByTenantIdAndJobIdOrderByAssignedAtAsc(String tenantId, UUID jobId);

    // Every assignment in the tenant in one query (requirements report), in
    // assignment order so each job's recruiters read as they were assigned.
    List<JobRecruiter> findByTenantIdOrderByAssignedAtAsc(String tenantId);

    Optional<JobRecruiter> findByTenantIdAndJobIdAndRecruiterUserId(String tenantId, UUID jobId, Integer recruiterUserId);

    boolean existsByTenantIdAndJobIdAndRecruiterUserId(String tenantId, UUID jobId, Integer recruiterUserId);

    void deleteByTenantIdAndJobId(String tenantId, UUID jobId);
}

