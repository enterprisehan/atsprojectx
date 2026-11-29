package com.handigital.talenthiring.applicationservice.repository;

import com.handigital.talenthiring.applicationservice.entity.ApplicationStatusHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ApplicationStatusHistoryRepository extends JpaRepository<ApplicationStatusHistory, UUID> {

    List<ApplicationStatusHistory> findByTenantIdAndApplicationIdOrderByCreatedAtAsc(
            String tenantId,
            UUID applicationId
    );

    /** Whether an internal event's id already recorded a transition on another application of the tenant. */
    boolean existsByTenantIdAndCorrelationIdAndApplicationIdNot(
            String tenantId,
            String correlationId,
            UUID applicationId
    );
}
