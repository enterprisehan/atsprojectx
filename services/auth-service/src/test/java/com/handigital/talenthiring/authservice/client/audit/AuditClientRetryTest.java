package com.handigital.talenthiring.authservice.client.audit;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientException;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AuditClientRetryTest {

    @Test
    void outageAndRecovery_buffersAndDeliversQueuedEvents() {
        AtomicBoolean serviceUp = new AtomicBoolean(false);

        // Subclass AuditClient with scheduler disabled for deterministic unit testing
        AuditClient client = new AuditClient("http://localhost:8092", "test-secret", true, 5, 100, false) {
            @Override
            public boolean sendHttp(AuditEventPayload payload) {
                if (!serviceUp.get()) {
                    throw new RestClientException("Audit service 503 Service Unavailable");
                }
                return true;
            }
        };

        AuditEventPayload payload = AuditEventPayload.builder()
                .eventId(UUID.randomUUID())
                .action("USER_LOGIN")
                .tenantId("tenant-alpha")
                .detail("Alice logged in")
                .build();

        // Step 1: During outage, direct emit fails and buffers into retryQueue
        client.emit(payload);
        assertEquals(1, client.getQueuedCount());
        assertEquals(0, client.getDeliveredCount());

        // Step 2: Audit Service recovers
        serviceUp.set(true);

        // Force processing of pending items
        client.processRetryQueue(System.currentTimeMillis() + 60000, true);

        // Step 3: Buffered event successfully delivered
        assertEquals(0, client.getQueuedCount());
        assertEquals(1, client.getDeliveredCount());

        client.shutdown();
    }

    @Test
    void boundedRetries_dropsEventAfterMaxAttemptsWithoutUnboundedLeak() {
        AuditClient client = new AuditClient("http://localhost:8092", "test-secret", true, 2, 100, false) {
            @Override
            public boolean sendHttp(AuditEventPayload payload) {
                throw new RestClientException("Connection refused");
            }
        };

        AuditEventPayload payload = AuditEventPayload.builder()
                .eventId(UUID.randomUUID())
                .action("LOGIN_FAILED")
                .detail("Login failed")
                .build();

        // Initial failure -> attempt 1 queued
        client.emit(payload);
        assertEquals(1, client.getQueuedCount());

        // Retry 1: attempt 2 queued
        client.processRetryQueue(System.currentTimeMillis() + 60000, true);
        assertEquals(1, client.getQueuedCount());

        // Retry 2: maxRetries reached -> dropped
        client.processRetryQueue(System.currentTimeMillis() + 60000, true);
        assertEquals(0, client.getQueuedCount());
        assertEquals(0, client.getDeliveredCount());

        client.shutdown();
    }
}
