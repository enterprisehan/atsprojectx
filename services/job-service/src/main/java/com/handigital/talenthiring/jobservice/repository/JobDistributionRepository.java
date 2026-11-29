package com.handigital.talenthiring.jobservice.repository;

import com.handigital.talenthiring.jobservice.entity.JobDistribution;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface JobDistributionRepository extends JpaRepository<JobDistribution, UUID> {

    List<JobDistribution> findByTenantIdAndJobId(String tenantId, UUID jobId);

    Optional<JobDistribution> findByTenantIdAndJobIdAndChannel(String tenantId, UUID jobId, String channel);
}
