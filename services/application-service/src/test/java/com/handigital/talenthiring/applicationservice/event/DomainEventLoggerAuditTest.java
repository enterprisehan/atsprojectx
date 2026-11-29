package com.handigital.talenthiring.applicationservice.event;

import com.handigital.talenthiring.applicationservice.client.audit.AuditClient;
import com.handigital.talenthiring.applicationservice.client.audit.AuditEventPayload;
import com.handigital.talenthiring.applicationservice.security.AuthenticatedUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class DomainEventLoggerAuditTest {

    @Mock
    private AuditClient auditClient;

    private DomainEventLogger domainEventLogger;

    @BeforeEach
    void setUp() {
        domainEventLogger = new DomainEventLogger(auditClient);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void onApplicationCreated_emitsAuditEvent() {
        UUID appId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        ApplicationCreatedEvent event = new ApplicationCreatedEvent(appId, "tenant-app-test", 50, jobId);

        domainEventLogger.on(event);

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("APPLICATION_CREATED", payload.action());
        assertEquals("APPLICATION", payload.module());
        assertEquals("application", payload.entityType());
        assertEquals(appId.toString(), payload.entityId());
        assertEquals("tenant-app-test", payload.tenantId());
    }

    @Test
    void onApplicationStatusChanged_emitsAuditEvent() {
        UUID appId = UUID.randomUUID();
        ApplicationStatusChangedEvent event = new ApplicationStatusChangedEvent(
                appId, "tenant-app-test", "APPLIED", "SCREENING", "hm.approve", 15
        );

        domainEventLogger.on(event);

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("APPLICATION_HM_APPROVE", payload.action());
        assertEquals("application", payload.entityType());
        assertEquals(appId.toString(), payload.entityId());
        assertEquals("APPLIED", payload.previousValue());
        assertEquals("SCREENING", payload.newValue());
        assertEquals(15, payload.actorId());
    }

    @Test
    void onApplicationStatusChanged_withActorNameAndRole_propagatesActorDetails() {
        UUID appId = UUID.randomUUID();
        ApplicationStatusChangedEvent event = new ApplicationStatusChangedEvent(
                appId, "tenant-app-test", "NEGOTIATION", "SELECTED", "selection.confirm",
                1, "admin", "SYSTEM_ADMIN"
        );

        domainEventLogger.on(event);

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("APPLICATION_SELECTION_CONFIRM", payload.action());
        assertEquals(1, payload.actorId());
        assertEquals("admin", payload.actorName());
        assertEquals("SYSTEM_ADMIN", payload.actorRole());
    }

    @Test
    void onApplicationStatusChanged_withSecurityContext_populatesActorFromSecurityContext() {
        AuthenticatedUser user = new AuthenticatedUser(2, "recruiter", "RECRUITER", "tenant-app-test", Set.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, null)
        );

        UUID appId = UUID.randomUUID();
        ApplicationStatusChangedEvent event = new ApplicationStatusChangedEvent(
                appId, "tenant-app-test", "APPLIED", "SCREENING", "hm.approve", null
        );

        domainEventLogger.on(event);

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("APPLICATION_HM_APPROVE", payload.action());
        assertEquals(2, payload.actorId());
        assertEquals("recruiter", payload.actorName());
        assertEquals("RECRUITER", payload.actorRole());
    }

    @Test
    void onLogisticsSubmitted_emitsAuditEvent() {
        UUID appId = UUID.randomUUID();
        LogisticsSubmittedEvent event = new LogisticsSubmittedEvent(appId, "tenant-app-test");

        domainEventLogger.on(event);

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("APPLICATION_LOGISTICS_SUBMITTED", payload.action());
        assertEquals(appId.toString(), payload.entityId());
    }

    @Test
    void onJdConfirmationResponded_emitsAuditEvent() {
        UUID appId = UUID.randomUUID();
        JdConfirmationRespondedEvent event = new JdConfirmationRespondedEvent(appId, "tenant-app-test", true);

        domainEventLogger.on(event);

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("APPLICATION_JD_CONFIRMED", payload.action());
        assertEquals("CONFIRMED", payload.newValue());
    }

    @Test
    void onApplicationOperationFailed_emitsFailedAuditEvent() {
        UUID appId = UUID.randomUUID();
        ApplicationOperationFailedEvent event = new ApplicationOperationFailedEvent(
                appId, "tenant-app-test", "APPLICATION_STATUS_CHANGE_FAILED",
                "APPLIED", "HIRED", "Invalid transition: APPLIED -> HIRED",
                5, "recruiter", "RECRUITER"
        );

        domainEventLogger.on(event);

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("APPLICATION_STATUS_CHANGE_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals(appId.toString(), payload.entityId());
        assertEquals("tenant-app-test", payload.tenantId());
        assertEquals("APPLIED", payload.previousValue());
        assertEquals("HIRED", payload.newValue());
        assertEquals("Invalid transition: APPLIED -> HIRED", payload.reason());
        assertEquals(5, payload.actorId());
    }
}
