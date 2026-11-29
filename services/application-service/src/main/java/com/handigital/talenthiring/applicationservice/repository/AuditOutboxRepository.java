package com.handigital.talenthiring.applicationservice.repository;

import com.handigital.talenthiring.applicationservice.entity.AuditOutboxEvent;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AuditOutboxRepository extends JpaRepository<AuditOutboxEvent, UUID> {

    @Query(value = "SELECT CURRENT_TIMESTAMP", nativeQuery = true)
    Instant currentDatabaseTime();

    @Query("SELECT a FROM AuditOutboxEvent a WHERE a.status = 'PENDING' AND a.nextAttemptAt <= :now ORDER BY a.nextAttemptAt ASC")
    List<AuditOutboxEvent> findDuePending(@Param("now") OffsetDateTime now, Pageable pageable);

    @Query(value = "SELECT * FROM audit_outbox WHERE status = 'PENDING' AND next_attempt_at <= :now AND (claim_expires_at IS NULL OR claim_expires_at <= :now) ORDER BY next_attempt_at ASC LIMIT :limit FOR UPDATE SKIP LOCKED", nativeQuery = true)
    List<AuditOutboxEvent> findDuePendingForUpdate(@Param("now") OffsetDateTime now, @Param("limit") int limit);

    @Query("SELECT a FROM AuditOutboxEvent a WHERE a.status = 'FAILED' ORDER BY a.failedAt ASC")
    List<AuditOutboxEvent> findFailed(Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM AuditOutboxEvent a WHERE a.id = :id")
    Optional<AuditOutboxEvent> findByIdForUpdate(@Param("id") UUID id);

    Optional<AuditOutboxEvent> findByEventId(UUID eventId);



    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true)
    @Query("UPDATE AuditOutboxEvent a SET a.claimExpiresAt = :newLease, a.nextAttemptAt = :newLease " +
           "WHERE a.id = :id AND a.claimToken = :claimToken AND a.status = 'PENDING'")
    int renewLeaseWithToken(@Param("id") UUID id,
                            @Param("claimToken") UUID claimToken,
                            @Param("newLease") OffsetDateTime newLease);

    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true)
    @Query("UPDATE AuditOutboxEvent a SET a.status = 'DELIVERED', a.deliveredAt = :now, a.lastError = NULL, a.claimToken = NULL, a.claimExpiresAt = NULL " +
           "WHERE a.id = :id AND a.claimToken = :claimToken AND a.status = 'PENDING'")
    int markDeliveredWithToken(@Param("id") UUID id,
                               @Param("claimToken") UUID claimToken,
                               @Param("now") OffsetDateTime now);

    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true)
    @Query("UPDATE AuditOutboxEvent a SET a.status = 'FAILED', a.failedAt = :now, a.lastError = :error, a.claimToken = NULL, a.claimExpiresAt = NULL " +
           "WHERE a.id = :id AND a.claimToken = :claimToken AND a.status = 'PENDING'")
    int markFailedWithToken(@Param("id") UUID id,
                            @Param("claimToken") UUID claimToken,
                            @Param("error") String error,
                            @Param("now") OffsetDateTime now);

    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true)
    @Query("UPDATE AuditOutboxEvent a SET a.attempts = a.attempts + 1, a.nextAttemptAt = :nextAttemptAt, a.lastError = :error, a.claimToken = NULL, a.claimExpiresAt = NULL " +
           "WHERE a.id = :id AND a.claimToken = :claimToken AND a.status = 'PENDING'")
    int scheduleRetryWithToken(@Param("id") UUID id,
                               @Param("claimToken") UUID claimToken,
                               @Param("error") String error,
                               @Param("nextAttemptAt") OffsetDateTime nextAttemptAt);

}
