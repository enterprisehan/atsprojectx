package com.handigital.talenthiring.auditservice.repository;

import com.handigital.talenthiring.auditservice.entity.AuditEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface AuditEventRepository extends JpaRepository<AuditEvent, Long>, JpaSpecificationExecutor<AuditEvent> {

    Optional<AuditEvent> findByEventId(UUID eventId);

    Optional<AuditEvent> findByIdAndTenantId(Long id, String tenantId);

    Optional<AuditEvent> findByEventIdAndTenantId(UUID eventId, String tenantId);
}
