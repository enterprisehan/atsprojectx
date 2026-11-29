package com.handigital.talenthiring.offerservice.controller;

import com.handigital.talenthiring.offerservice.client.audit.AuditClient;
import com.handigital.talenthiring.offerservice.client.audit.AuditEventPayload;
import com.handigital.talenthiring.offerservice.dto.ApiResponse;
import com.handigital.talenthiring.offerservice.dto.CandidateOfferRespondRequest;
import com.handigital.talenthiring.offerservice.dto.CreateOfferRequest;
import com.handigital.talenthiring.offerservice.dto.OfferPublicLinkResponse;
import com.handigital.talenthiring.offerservice.dto.OfferResponse;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.exception.ApplicationNotEligibleForOfferException;
import com.handigital.talenthiring.offerservice.exception.DuplicateOfferException;
import com.handigital.talenthiring.offerservice.exception.EmploymentTypeMismatchException;
import com.handigital.talenthiring.offerservice.exception.InvalidOfferTransitionException;
import com.handigital.talenthiring.offerservice.exception.OfferExpiredException;
import com.handigital.talenthiring.offerservice.exception.OfferNotPendingException;
import com.handigital.talenthiring.offerservice.security.AuthenticatedUser;
import com.handigital.talenthiring.offerservice.service.OfferService;
import com.handigital.talenthiring.offerservice.service.PublicOfferService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OfferAuditControllerTest {

    @Mock
    private OfferService offerService;

    @Mock
    private PublicOfferService publicOfferService;

    @Mock
    private AuditClient auditClient;

    private OfferController controller;

    private final AuthenticatedUser principal = new AuthenticatedUser(
            15, "recruiter@example.com", "STAFF", "tenant-offer-test", Set.of("offer.manage", "candidate.view")
    );

    @BeforeEach
    void setUp() {
        controller = new OfferController(offerService, publicOfferService, auditClient);
    }

    @Test
    void createOffer_emitsOfferCreatedAuditEvent() {
        UUID offerId = UUID.randomUUID();
        CreateOfferRequest request = new CreateOfferRequest();
        OfferResponse mockResponse = new OfferResponse(
                offerId, UUID.randomUUID(), 10, UUID.randomUUID(), 15, "Recruiter", "Candidate",
                "Engineer", EmploymentType.FULL_TIME, BigDecimal.valueOf(150000), "USD", OfferStatus.PENDING,
                OffsetDateTime.now().plusDays(7), null, null, null, null, OffsetDateTime.now(), OffsetDateTime.now()
        );

        when(offerService.create(any(), eq(principal))).thenReturn(mockResponse);

        ResponseEntity<ApiResponse<OfferResponse>> response = controller.create(request, principal);

        assertEquals(201, response.getStatusCode().value());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("OFFER_CREATED", payload.action());
        assertEquals("OFFER", payload.module());
        assertEquals("offer", payload.entityType());
        assertEquals(offerId.toString(), payload.entityId());
        assertEquals("tenant-offer-test", payload.tenantId());
        assertEquals(15, payload.actorId());
        assertEquals("PENDING", payload.newValue());
    }

    @Test
    void createOffer_whenApplicationNotEligible_emitsFailedAuditEventAndThrows() {
        CreateOfferRequest request = new CreateOfferRequest();
        when(offerService.create(any(), eq(principal)))
                .thenThrow(new ApplicationNotEligibleForOfferException("Application is in status REJECTED"));

        assertThrows(ApplicationNotEligibleForOfferException.class, () -> controller.create(request, principal));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("OFFER_CREATION_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals("OFFER", payload.module());
        assertEquals("offer", payload.entityType());
        assertEquals("tenant-offer-test", payload.tenantId());
        assertEquals(15, payload.actorId());
    }

    @Test
    void createOffer_whenDuplicateOffer_emitsFailedAuditEventAndThrows() {
        CreateOfferRequest request = new CreateOfferRequest();
        when(offerService.create(any(), eq(principal)))
                .thenThrow(new DuplicateOfferException("Application already has a pending offer"));

        assertThrows(DuplicateOfferException.class, () -> controller.create(request, principal));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("OFFER_CREATION_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
    }

    @Test
    void createOffer_whenEmploymentTypeMismatch_emitsFailedAuditEventAndThrows() {
        CreateOfferRequest request = new CreateOfferRequest();
        when(offerService.create(any(), eq(principal)))
                .thenThrow(new EmploymentTypeMismatchException("Employment type mismatch"));

        assertThrows(EmploymentTypeMismatchException.class, () -> controller.create(request, principal));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("OFFER_CREATION_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
    }

    @Test
    void withdrawOffer_emitsOfferWithdrawnAuditEvent() {
        UUID offerId = UUID.randomUUID();
        OfferResponse mockResponse = new OfferResponse(
                offerId, UUID.randomUUID(), 10, UUID.randomUUID(), 15, "Recruiter", "Candidate",
                "Engineer", EmploymentType.FULL_TIME, BigDecimal.valueOf(150000), "USD", OfferStatus.WITHDRAWN,
                OffsetDateTime.now().plusDays(7), null, null, null, OffsetDateTime.now(), OffsetDateTime.now(), OffsetDateTime.now()
        );

        when(offerService.withdraw(eq(offerId), eq(principal))).thenReturn(mockResponse);

        ApiResponse<OfferResponse> response = controller.withdraw(offerId, principal);

        assertEquals("success", response.status());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("OFFER_WITHDRAWN", payload.action());
        assertEquals(offerId.toString(), payload.entityId());
        assertEquals("WITHDRAWN", payload.newValue());
    }

    @Test
    void withdrawOffer_whenInvalidTransition_emitsFailedAuditEventAndThrows() {
        UUID offerId = UUID.randomUUID();
        when(offerService.withdraw(eq(offerId), eq(principal)))
                .thenThrow(new InvalidOfferTransitionException("Cannot transition from ACCEPTED to WITHDRAWN"));

        assertThrows(InvalidOfferTransitionException.class, () -> controller.withdraw(offerId, principal));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("OFFER_WITHDRAW_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals(offerId.toString(), payload.entityId());
    }

    @Test
    void issuePublicLink_emitsOfferLinkIssuedAuditEvent() {
        UUID offerId = UUID.randomUUID();
        OfferPublicLinkResponse linkResponse = new OfferPublicLinkResponse(offerId, "https://offer.test/review?token=xyz", OffsetDateTime.now().plusDays(7));

        when(publicOfferService.issueLink(eq(offerId), eq(principal))).thenReturn(linkResponse);

        ApiResponse<OfferPublicLinkResponse> response = controller.issuePublicLink(offerId, principal);

        assertEquals("success", response.status());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("OFFER_LINK_ISSUED", payload.action());
        assertEquals(offerId.toString(), payload.entityId());
    }

    @Test
    void issuePublicLink_whenOfferNotPending_emitsFailedAuditEventAndThrows() {
        UUID offerId = UUID.randomUUID();
        when(publicOfferService.issueLink(eq(offerId), eq(principal)))
                .thenThrow(new OfferNotPendingException("Offer is not pending"));

        assertThrows(OfferNotPendingException.class, () -> controller.issuePublicLink(offerId, principal));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("OFFER_STATUS_CHANGE_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals(offerId.toString(), payload.entityId());
    }

    @Test
    void respondToMyOffer_whenOfferExpired_emitsFailedAuditEventAndThrows() {
        UUID applicationId = UUID.randomUUID();
        CandidateOfferRespondRequest request = new CandidateOfferRespondRequest("ACCEPT", null);
        when(offerService.respondToMyOffer(eq(applicationId), eq(request), eq(principal)))
                .thenThrow(new OfferExpiredException("Offer has expired"));

        assertThrows(OfferExpiredException.class, () -> controller.respondToMyOffer(applicationId, request, principal));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("OFFER_ACCEPT_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
    }
}
