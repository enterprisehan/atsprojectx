package com.handigital.talenthiring.notificationservice.repository;

import com.handigital.talenthiring.notificationservice.entity.DeliveryAttempt;
import com.handigital.talenthiring.notificationservice.entity.DeliveryAttemptStatus;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Tenant-scoped, like NotificationRepository: the bare Repository, so no
 * unscoped findById/findAll/delete exists. Used by the dispatcher only —
 * never exposed through a controller.
 *
 * The database is the concurrency authority: uq_delivery_attempts_notification_attempt
 * keeps attempt numbers unique and uq_delivery_attempts_one_started allows at
 * most one STARTED attempt per notification.
 */
public interface DeliveryAttemptRepository extends Repository<DeliveryAttempt, UUID> {

    DeliveryAttempt save(DeliveryAttempt attempt);

    /** Flushes so the unique keys are checked inside the claim transaction. */
    DeliveryAttempt saveAndFlush(DeliveryAttempt attempt);

    Optional<DeliveryAttempt> findByTenantIdAndId(String tenantId, UUID id);

    List<DeliveryAttempt> findByTenantIdAndNotificationIdOrderByAttemptNumberAsc(String tenantId, UUID notificationId);

    /** The highest attempt number so far, 0 when there is none. */
    @Query("""
            select coalesce(max(a.attemptNumber), 0) from DeliveryAttempt a
            where a.tenantId = :tenantId and a.notificationId = :notificationId
            """)
    int findLatestAttemptNumber(@Param("tenantId") String tenantId, @Param("notificationId") UUID notificationId);

    /** The notification's running (STARTED) attempt, if any — at most one (uq_delivery_attempts_one_started). */
    Optional<DeliveryAttempt> findByTenantIdAndNotificationIdAndStatus(String tenantId, UUID notificationId,
                                                                      DeliveryAttemptStatus status);

    /** Is an attempt currently running (STARTED) for this notification? */
    boolean existsByTenantIdAndNotificationIdAndStatus(String tenantId, UUID notificationId, DeliveryAttemptStatus status);
}
