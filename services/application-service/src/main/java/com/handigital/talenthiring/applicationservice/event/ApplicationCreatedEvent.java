package com.handigital.talenthiring.applicationservice.event;

import java.util.UUID;

/**
 * Domain events in this package are published in-process via Spring's
 * {@link org.springframework.context.ApplicationEventPublisher} — a
 * placeholder for the real outbox/broker described in the migration audit,
 * which does not exist anywhere in this system yet (no Kafka/RabbitMQ
 * dependency, no outbox table, in any of the four Java services). This is
 * intentionally NOT a substitute for that: publishing in-process means an
 * event is lost if the process crashes between commit and listener
 * execution, which an outbox specifically prevents. It exists so every call
 * site that should eventually publish a real event already does the
 * publish call, the event shape is settled, and no business service ever
 * sends email/notifications directly (see {@code NoOpDomainEventListener}) —
 * swapping the publisher for a real outbox-backed one later is a
 * configuration change, not a call-site rewrite.
 */
public record ApplicationCreatedEvent(
        UUID applicationId,
        String tenantId,
        Integer candidateId,
        UUID jobId,
        Integer actorUserId,
        String actorName,
        String actorRole) {

    public ApplicationCreatedEvent(UUID applicationId, String tenantId, Integer candidateId, UUID jobId) {
        this(applicationId, tenantId, candidateId, jobId, null, null, null);
    }
}
