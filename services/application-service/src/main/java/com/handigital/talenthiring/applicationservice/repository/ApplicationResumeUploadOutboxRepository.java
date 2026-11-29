package com.handigital.talenthiring.applicationservice.repository;

import com.handigital.talenthiring.applicationservice.entity.ApplicationResumeUploadEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * application_resume_upload_outbox (V13). Every write is one guarded SQL
 * statement — status and bytes change together, and a row that is no longer
 * PENDING is never touched again — and no query except
 * {@link #findPendingPayload} reads the content column, so claiming a batch
 * never pulls megabytes of resumes into memory. All methods that write must
 * run inside a transaction.
 */
public interface ApplicationResumeUploadOutboxRepository extends JpaRepository<ApplicationResumeUploadEvent, UUID> {

    /** Identifiers of a claimed row; never the bytes. */
    interface Claim {
        UUID getId();
        String getTenantId();
        UUID getApplicationId();
        Integer getAttempts();
    }

    /** What the relay uploads for one PENDING row. */
    interface Payload {
        String getOriginalFilename();
        byte[] getContent();
        String getContentSha256();
    }

    /** @return 1 when queued, 0 when this application already has a row (one resume per application) */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into application_resume_upload_outbox
                (id, tenant_id, application_id, original_filename, content, content_size, content_sha256,
                 status, attempts, next_attempt_at, created_at, updated_at)
            values (:id, :tenantId, :applicationId, :originalFilename, :content, :contentSize, :contentSha256,
                    'PENDING', 0, :now, :now, :now)
            on conflict (application_id) do nothing
            """, nativeQuery = true)
    int enqueue(@Param("id") UUID id,
                @Param("tenantId") String tenantId,
                @Param("applicationId") UUID applicationId,
                @Param("originalFilename") String originalFilename,
                @Param("content") byte[] content,
                @Param("contentSize") int contentSize,
                @Param("contentSha256") String contentSha256,
                @Param("now") OffsetDateTime now);

    /**
     * Locks up to {@code limit} due PENDING rows, oldest first, skipping rows
     * another relay instance holds. Identifiers only.
     */
    @Query(value = """
            select id as id, tenant_id as tenantId, application_id as applicationId, attempts as attempts
            from application_resume_upload_outbox
            where status = 'PENDING' and next_attempt_at <= :now
            order by created_at, id
            limit :limit
            for update skip locked
            """, nativeQuery = true)
    List<Claim> lockDuePending(@Param("now") OffsetDateTime now, @Param("limit") int limit);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update application_resume_upload_outbox
            set next_attempt_at = :claimedUntil, updated_at = :now
            where id in (:ids) and status = 'PENDING'
            """, nativeQuery = true)
    int claimUntil(@Param("ids") Collection<UUID> ids,
                   @Param("claimedUntil") OffsetDateTime claimedUntil,
                   @Param("now") OffsetDateTime now);

    @Query(value = """
            select original_filename as originalFilename, content as content, content_sha256 as contentSha256
            from application_resume_upload_outbox
            where id = :id and status = 'PENDING'
            """, nativeQuery = true)
    Optional<Payload> findPendingPayload(@Param("id") UUID id);

    /** Clears the bytes in the same statement. @return 1, or 0 if the row is no longer PENDING */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update application_resume_upload_outbox
            set status = 'DELIVERED', document_id = :documentId, content = null, attempts = attempts + 1,
                last_error_code = null, delivered_at = :now, updated_at = :now
            where id = :id and status = 'PENDING'
            """, nativeQuery = true)
    int markDelivered(@Param("id") UUID id, @Param("documentId") UUID documentId, @Param("now") OffsetDateTime now);

    /** Clears the bytes in the same statement. @return 1, or 0 if the row is no longer PENDING */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update application_resume_upload_outbox
            set status = 'FAILED', content = null, attempts = attempts + :attemptIncrement,
                last_error_code = :errorCode, failed_at = :now, updated_at = :now
            where id = :id and status = 'PENDING'
            """, nativeQuery = true)
    int markFailed(@Param("id") UUID id, @Param("errorCode") String errorCode,
                   @Param("attemptIncrement") int attemptIncrement, @Param("now") OffsetDateTime now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update application_resume_upload_outbox
            set attempts = attempts + 1, last_error_code = :errorCode, next_attempt_at = :nextAttemptAt,
                updated_at = :now
            where id = :id and status = 'PENDING'
            """, nativeQuery = true)
    int scheduleRetry(@Param("id") UUID id, @Param("errorCode") String errorCode,
                      @Param("nextAttemptAt") OffsetDateTime nextAttemptAt, @Param("now") OffsetDateTime now);

    /** PENDING rows created before {@code createdBefore} become FAILED (EXPIRED) and lose their bytes. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update application_resume_upload_outbox
            set status = 'FAILED', content = null, last_error_code = 'EXPIRED', failed_at = :now, updated_at = :now
            where status = 'PENDING' and created_at < :createdBefore
            """, nativeQuery = true)
    int expirePendingCreatedBefore(@Param("createdBefore") OffsetDateTime createdBefore,
                                   @Param("now") OffsetDateTime now);

    /** DELIVERED rows only (no bytes; the application keeps the document id). FAILED rows are kept for operators. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            delete from application_resume_upload_outbox
            where status = 'DELIVERED' and delivered_at < :deliveredBefore
            """, nativeQuery = true)
    int deleteDeliveredBefore(@Param("deliveredBefore") OffsetDateTime deliveredBefore);

    Optional<ApplicationResumeUploadEvent> findByTenantIdAndApplicationId(String tenantId, UUID applicationId);
}
