package com.handigital.talenthiring.authservice.repository;

import com.handigital.talenthiring.authservice.entity.CandidateProvisioningEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.UUID;

public interface CandidateProvisioningEventRepository extends JpaRepository<CandidateProvisioningEvent, UUID> {

    /**
     * Claims an event for processing inside the current transaction.
     *
     * @return 1 when this transaction now owns the event; 0 when it was already
     *         processed (a concurrent delivery of the same event waits here for
     *         the first to commit, then gets 0 — never a second provisioning)
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into candidate_provisioning_events (event_id, tenant_id, source_service, candidate_id, created_at)
            values (:eventId, :tenantId, :sourceService, :candidateId, :now)
            on conflict (event_id) do nothing
            """, nativeQuery = true)
    int claim(@Param("eventId") UUID eventId,
              @Param("tenantId") String tenantId,
              @Param("sourceService") String sourceService,
              @Param("candidateId") Integer candidateId,
              @Param("now") OffsetDateTime now);
}
