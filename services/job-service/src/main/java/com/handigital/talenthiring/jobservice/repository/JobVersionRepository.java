package com.handigital.talenthiring.jobservice.repository;

import com.handigital.talenthiring.jobservice.entity.JobVersion;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface JobVersionRepository extends JpaRepository<JobVersion, Long> {

    Page<JobVersion> findByTenantIdAndJobIdOrderByVersionNumberDesc(String tenantId, UUID jobId, Pageable pageable);

    Optional<JobVersion> findByTenantIdAndJobIdAndVersionNumber(String tenantId, UUID jobId, Integer versionNumber);

    int countByTenantIdAndJobId(String tenantId, UUID jobId);
}
