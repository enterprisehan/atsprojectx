package com.handigital.talenthiring.notificationservice.repository;

import com.handigital.talenthiring.notificationservice.entity.Notification;
import com.handigital.talenthiring.notificationservice.entity.RecipientType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * Every read is tenant scoped. This extends the bare {@link Repository} rather
 * than JpaRepository on purpose (same as offer-service), so no unscoped
 * findById/findAll/delete is exposed.
 */
public interface NotificationRepository extends Repository<Notification, UUID> {

    Notification save(Notification notification);

    /** Flushes so the database constraints (including the idempotency key) surface immediately. */
    Notification saveAndFlush(Notification notification);

    Optional<Notification> findByTenantIdAndId(String tenantId, UUID id);

    boolean existsByTenantIdAndId(String tenantId, UUID id);

    /**
     * The dispatcher's re-read when it records an attempt's result, under a row
     * lock: serialises with a concurrent reclaim of the same notification.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from Notification n where n.tenantId = :tenantId and n.id = :id")
    Optional<Notification> findByTenantIdAndIdForUpdate(@Param("tenantId") String tenantId, @Param("id") UUID id);

    /** The row holding this intake idempotency identity (uq_notifications_idempotency), if any. */
    @Query("""
            select n from Notification n
            where n.tenantId = :tenantId
              and n.sourceService = :sourceService
              and n.sourceEventId = :sourceEventId
              and n.notificationType = :notificationType
              and n.recipientType = :recipientType
              and n.recipientId = :recipientId
            """)
    Optional<Notification> findByIdempotencyKey(
            @Param("tenantId") String tenantId,
            @Param("sourceService") String sourceService,
            @Param("sourceEventId") UUID sourceEventId,
            @Param("notificationType") String notificationType,
            @Param("recipientType") RecipientType recipientType,
            @Param("recipientId") String recipientId
    );
}
