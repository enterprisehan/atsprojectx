package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.offerservice.client.CandidateServiceClient;
import com.handigital.talenthiring.offerservice.client.JobServiceClient;
import com.handigital.talenthiring.offerservice.dto.CandidateOfferRespondRequest;
import com.handigital.talenthiring.offerservice.dto.OfferResponse;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferOutboxEvent;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.exception.OfferExpiredException;
import com.handigital.talenthiring.offerservice.exception.OfferNotPendingException;
import com.handigital.talenthiring.offerservice.mapper.OfferMapper;
import com.handigital.talenthiring.offerservice.repository.OfferOutboxRepository;
import com.handigital.talenthiring.offerservice.repository.OfferRepository;
import com.handigital.talenthiring.offerservice.security.AuthenticatedUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CandidateOfferPortalUnitTest {

    @Mock
    private OfferRepository offerRepository;
    @Mock
    private ApplicationServiceClient applicationServiceClient;
    @Mock
    private CandidateServiceClient candidateServiceClient;
    @Mock
    private JobServiceClient jobServiceClient;
    @Mock
    private OfferOutboxRepository outboxRepository;
    @Mock
    private OfferMapper offerMapper;

    private OfferOutcomeEvents outcomeEvents;
    private OfferService offerService;
    private AuthenticatedUser candidateUser;

    private final String tenantId = "default";
    private final UUID applicationId = UUID.randomUUID();
    private final UUID offerId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        outcomeEvents = new OfferOutcomeEvents(tools.jackson.databind.json.JsonMapper.builder().build());
        offerService = new OfferService(
                offerRepository,
                applicationServiceClient,
                candidateServiceClient,
                jobServiceClient,
                offerMapper,
                null,
                outboxRepository,
                outcomeEvents
        );
        candidateUser = new AuthenticatedUser(
                101,
                "akash@example.com",
                "CANDIDATE",
                tenantId,
                Set.of("candidate_portal.view"),
                101
        );
        lenient().when(offerMapper.toResponse(any(Offer.class))).thenAnswer(inv -> {
            Offer o = inv.getArgument(0);
            return new OfferResponse(
                    offerId,
                    o.getApplicationId(),
                    o.getCandidateId(),
                    o.getJobId(),
                    o.getCreatorUserId(),
                    o.getCreatedByName(),
                    o.getCandidateName(),
                    o.getJobTitle(),
                    o.getEmploymentType(),
                    o.getSalary(),
                    o.getCurrency(),
                    o.getStatus(),
                    o.getExpiresAt(),
                    o.getAcceptedAt(),
                    o.getDeclinedAt(),
                    o.getDeclineReason(),
                    o.getWithdrawnAt(),
                    OffsetDateTime.now(OfferService.PROJECT_ZONE),
                    OffsetDateTime.now(OfferService.PROJECT_ZONE)
            );
        });
    }

    private Offer createTestOffer(OfferStatus status, OffsetDateTime expiresAt) {
        Offer offer = new Offer(
                tenantId,
                applicationId,
                101,
                UUID.randomUUID(),
                1,
                "Admin",
                "Akash",
                "Network Engineer L-5",
                EmploymentType.FULL_TIME,
                new BigDecimal("9999999.00"),
                "INR"
        );
        offer.setStatus(status);
        offer.setExpiresAt(expiresAt);
        return offer;
    }

    @Test
    void getMyOfferForApplication_returnsLatestOffer_whenPresent() {
        Offer offer = createTestOffer(OfferStatus.PENDING, OffsetDateTime.now(OfferService.PROJECT_ZONE).plusDays(10));

        when(offerRepository.findFirstByTenantIdAndApplicationIdOrderByCreatedAtDesc(tenantId, applicationId))
                .thenReturn(Optional.of(offer));

        OfferResponse response = offerService.getMyOfferForApplication(applicationId, candidateUser);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(offerId);
        assertThat(response.candidateName()).isEqualTo("Akash");
        assertThat(response.status()).isEqualTo(OfferStatus.PENDING);
        assertThat(response.salary()).isEqualByComparingTo("9999999.00");
    }

    @Test
    void getMyOfferForApplication_throwsNotFound_whenNotFound() {
        when(offerRepository.findFirstByTenantIdAndApplicationIdOrderByCreatedAtDesc(tenantId, applicationId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> offerService.getMyOfferForApplication(applicationId, candidateUser))
                .isInstanceOf(com.handigital.talenthiring.offerservice.exception.OfferNotFoundException.class);
    }

    @Test
    void getMyOfferForApplication_throwsNotFound_whenBelongsToAnotherCandidate() {
        Offer otherCandidateOffer = new Offer(
                tenantId,
                applicationId,
                999, // different candidate
                UUID.randomUUID(),
                1,
                "Admin",
                "Other Candidate",
                "Engineer",
                EmploymentType.FULL_TIME,
                new BigDecimal("500000.00"),
                "INR"
        );
        when(offerRepository.findFirstByTenantIdAndApplicationIdOrderByCreatedAtDesc(tenantId, applicationId))
                .thenReturn(Optional.of(otherCandidateOffer));

        assertThatThrownBy(() -> offerService.getMyOfferForApplication(applicationId, candidateUser))
                .isInstanceOf(com.handigital.talenthiring.offerservice.exception.OfferNotFoundException.class);
    }

    @Test
    void getMyOfferForApplication_throwsForbidden_whenCallerIsNotBoundCandidate() {
        AuthenticatedUser staffUser = new AuthenticatedUser(
                1,
                "staff@example.com",
                "EMPLOYEE",
                tenantId,
                Set.of("candidate.view")
        );

        assertThatThrownBy(() -> offerService.getMyOfferForApplication(applicationId, staffUser))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    @Test
    void respondToMyOffer_acceptsPendingOffer_andWritesOutbox() {
        Offer offer = createTestOffer(OfferStatus.PENDING, OffsetDateTime.now(OfferService.PROJECT_ZONE).plusDays(10));

        when(offerRepository.findFirstByTenantIdAndApplicationIdAndStatusForUpdate(tenantId, applicationId, OfferStatus.PENDING))
                .thenReturn(Optional.of(offer));
        when(offerRepository.saveAndFlush(any(Offer.class))).thenAnswer(inv -> inv.getArgument(0));

        CandidateOfferRespondRequest req = new CandidateOfferRespondRequest("ACCEPT", null);
        OfferResponse result = offerService.respondToMyOffer(applicationId, req, candidateUser);

        assertThat(result.status()).isEqualTo(OfferStatus.ACCEPTED);
        assertThat(offer.getStatus()).isEqualTo(OfferStatus.ACCEPTED);
        assertThat(offer.getAcceptedAt()).isNotNull();

        verify(outboxRepository).saveAndFlush(any(OfferOutboxEvent.class));
    }

    @Test
    void respondToMyOffer_declinesPendingOffer() {
        Offer offer = createTestOffer(OfferStatus.PENDING, OffsetDateTime.now(OfferService.PROJECT_ZONE).plusDays(10));

        when(offerRepository.findFirstByTenantIdAndApplicationIdAndStatusForUpdate(tenantId, applicationId, OfferStatus.PENDING))
                .thenReturn(Optional.of(offer));
        when(offerRepository.saveAndFlush(any(Offer.class))).thenAnswer(inv -> inv.getArgument(0));

        CandidateOfferRespondRequest req = new CandidateOfferRespondRequest("DECLINE", "Location mismatch");
        OfferResponse result = offerService.respondToMyOffer(applicationId, req, candidateUser);

        assertThat(result.status()).isEqualTo(OfferStatus.DECLINED);
        assertThat(offer.getStatus()).isEqualTo(OfferStatus.DECLINED);
        assertThat(offer.getDeclinedAt()).isNotNull();
        assertThat(offer.getDeclineReason()).isEqualTo("Location mismatch");
        assertThat(result.declineReason()).isEqualTo("Location mismatch");

        verify(outboxRepository).saveAndFlush(any(OfferOutboxEvent.class));
    }

    @Test
    void respondToMyOffer_throwsConflict_whenOfferExpired() {
        Offer offer = createTestOffer(OfferStatus.PENDING, OffsetDateTime.now(OfferService.PROJECT_ZONE).minusDays(2));

        when(offerRepository.findFirstByTenantIdAndApplicationIdAndStatusForUpdate(tenantId, applicationId, OfferStatus.PENDING))
                .thenReturn(Optional.of(offer));

        CandidateOfferRespondRequest req = new CandidateOfferRespondRequest("ACCEPT", null);
        assertThatThrownBy(() -> offerService.respondToMyOffer(applicationId, req, candidateUser))
                .isInstanceOf(OfferExpiredException.class)
                .hasMessageContaining("expired");
    }
}
