package com.handigital.talenthiring.jobservice.repository;

import com.handigital.talenthiring.jobservice.entity.JobApprovalHistory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface JobApprovalHistoryRepository extends JpaRepository<JobApprovalHistory, Long> {

    Page<JobApprovalHistory> findByTenantIdAndJobIdOrderByActedAtDesc(String tenantId, UUID jobId, Pageable pageable);
}
