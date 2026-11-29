package com.handigital.talenthiring.applicationservice.client.audit;



import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;

import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.beans.factory.annotation.Value;

import org.springframework.http.MediaType;

import org.springframework.http.client.SimpleClientHttpRequestFactory;

import org.springframework.stereotype.Component;

import org.springframework.web.client.RestClient;



import java.time.Duration;
import java.util.UUID;

import java.util.ArrayList;

import java.util.List;

import java.util.concurrent.BlockingQueue;

import java.util.concurrent.Executors;

import java.util.concurrent.LinkedBlockingQueue;

import java.util.concurrent.ScheduledExecutorService;

import java.util.concurrent.TimeUnit;

import java.util.concurrent.atomic.AtomicInteger;



/**

 * Resilient Audit Client with bounded in-memory retry queue and exponential backoff.

 */

@Component

public class AuditClient {



    private static final Logger log = LoggerFactory.getLogger(AuditClient.class);

    private static final int DEFAULT_MAX_RETRIES = 5;

    private static final int DEFAULT_QUEUE_CAPACITY = 5000;



    private final RestClient restClient;

    private final String internalSecret;

    private final boolean enabled;

    private final int maxRetries;

    private final BlockingQueue<QueuedEvent> retryQueue;

    private final ScheduledExecutorService retryScheduler;

    private final AtomicInteger deliveredCount = new AtomicInteger(0);



    public record QueuedEvent(AuditEventPayload payload, int attempt, long nextAttemptEpochMs) {}



    @Autowired

    public AuditClient(

            @Value("${audit.service-url:http://localhost:8092}") String auditServiceUrl,

            @Value("${audit.internal-secret:}") String internalSecret,

            @Value("${audit.client.enabled:true}") boolean enabled

    ) {

        this(auditServiceUrl, internalSecret, enabled, DEFAULT_MAX_RETRIES, DEFAULT_QUEUE_CAPACITY, true);

    }



    public AuditClient(String auditServiceUrl, String internalSecret, boolean enabled, int maxRetries, int queueCapacity, boolean startScheduler) {

        this.internalSecret = internalSecret;

        this.enabled = enabled;

        this.maxRetries = maxRetries;

        this.retryQueue = new LinkedBlockingQueue<>(queueCapacity);



        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();

        factory.setConnectTimeout(Duration.ofMillis(1000));

        factory.setReadTimeout(Duration.ofMillis(2000));

        this.restClient = RestClient.builder()

                .baseUrl(auditServiceUrl)

                .requestFactory(factory)

                .build();



        this.retryScheduler = Executors.newSingleThreadScheduledExecutor(r -> {

            Thread t = new Thread(r, "audit-client-retry-worker");

            t.setDaemon(true);

            return t;

        });



        if (enabled && startScheduler) {

            this.retryScheduler.scheduleWithFixedDelay(this::processRetryQueue, 1000, 1000, TimeUnit.MILLISECONDS);

        }

    }



    public void emit(AuditEventPayload payload) {

        if (!enabled || payload == null) return;

        try {

            sendHttp(payload);

            deliveredCount.incrementAndGet();

        } catch (Exception ex) {

            log.warn("Direct audit event delivery failed [action={}, eventId={}]: {}. Buffering for retry.",

                    payload.action(), payload.eventId(), ex.getMessage());

            enqueueRetry(payload, 1, 1000);

        }

    }



    public void emitFailure(AuditEventPayload payload) {

        if (!enabled || payload == null) return;

        AuditEventPayload failurePayload = payload;

        if (payload.outcome() == null || !"FAILED".equalsIgnoreCase(payload.outcome())) {

            failurePayload = AuditEventPayload.builder()

                    .eventId(payload.eventId() != null ? payload.eventId() : UUID.randomUUID())

                    .tenantId(payload.tenantId())

                    .action(payload.action())

                    .module(payload.module())

                    .entityType(payload.entityType())

                    .entityId(payload.entityId())

                    .actorId(payload.actorId())

                    .actorName(payload.actorName())

                    .actorRole(payload.actorRole())

                    .previousValue(payload.previousValue())

                    .newValue(payload.newValue())

                    .reason(payload.reason())

                    .detail(payload.detail())

                    .outcome("FAILED")

                    .sourceService(payload.sourceService())

                    .correlationId(payload.correlationId())

                    .ipAddress(payload.ipAddress())

                    .userAgent(payload.userAgent())

                    .occurredAt(payload.occurredAt())

                    .build();

        }

        emit(failurePayload);

    }



    public boolean sendHttp(AuditEventPayload payload) {

        var req = restClient.post()

                .uri("/api/v1/audit/events")

                .header("X-Internal-Service-Key", internalSecret)

                .header("X-Source-Service", payload.sourceService())

                .contentType(MediaType.APPLICATION_JSON)

                .body(payload);

        String correlationId = org.slf4j.MDC.get("correlationId");

        if (correlationId == null || correlationId.isBlank()) {

            correlationId = payload.correlationId();

        }

        if (correlationId != null && !correlationId.isBlank()) {

            req.header("X-Correlation-Id", correlationId);

        }

        req.retrieve().toBodilessEntity();

        return true;

    }



    private void enqueueRetry(AuditEventPayload payload, int attempt, long delayMs) {

        long nextAttempt = System.currentTimeMillis() + delayMs;

        boolean enqueued = retryQueue.offer(new QueuedEvent(payload, attempt, nextAttempt));

        if (!enqueued) {

            log.error("Audit client retry buffer full (capacity {}). Dropping audit event [action={}, eventId={}].",

                    retryQueue.size(), payload.action(), payload.eventId());

        }

    }



    public void processRetryQueue() {

        processRetryQueue(System.currentTimeMillis(), false);

    }



    public void processRetryQueue(long now, boolean force) {

        if (retryQueue.isEmpty()) return;

        List<QueuedEvent> pending = new ArrayList<>();

        retryQueue.drainTo(pending);



        for (QueuedEvent item : pending) {

            if (!force && item.nextAttemptEpochMs() > now) {

                retryQueue.offer(item);

                continue;

            }

            String corrId = item.payload().correlationId();

            if (corrId != null && !corrId.isBlank()) {

                org.slf4j.MDC.put("correlationId", corrId);

            }

            try {

                sendHttp(item.payload());

                deliveredCount.incrementAndGet();

                log.info("Successfully delivered retried audit event [action={}, eventId={}, attempt={}]",

                        item.payload().action(), item.payload().eventId(), item.attempt());

            } catch (Exception ex) {

                if (item.attempt() < maxRetries) {

                    long backoffDelay = (long) Math.min(30000, 1000 * Math.pow(2, item.attempt()));

                    log.warn("Retry failed for audit event [action={}, eventId={}, attempt={}/{}]: {}. Next retry in {} ms.",

                            item.payload().action(), item.payload().eventId(), item.attempt(), maxRetries, ex.getMessage(), backoffDelay);

                    enqueueRetry(item.payload(), item.attempt() + 1, backoffDelay);

                } else {

                    log.error("Audit event [action={}, eventId={}] permanently failed after {} attempts: {}",

                            item.payload().action(), item.payload().eventId(), maxRetries, ex.getMessage());

                }

            } finally {

                org.slf4j.MDC.remove("correlationId");

            }

        }

    }



    public int getQueuedCount() {

        return retryQueue.size();

    }



    public int getDeliveredCount() {

        return deliveredCount.get();

    }



    @PreDestroy

    public void shutdown() {

        retryScheduler.shutdown();

        try {

            if (!retryScheduler.awaitTermination(2, TimeUnit.SECONDS)) {

                retryScheduler.shutdownNow();

            }

        } catch (InterruptedException ignored) {

            retryScheduler.shutdownNow();

            Thread.currentThread().interrupt();

        }

    }

}

