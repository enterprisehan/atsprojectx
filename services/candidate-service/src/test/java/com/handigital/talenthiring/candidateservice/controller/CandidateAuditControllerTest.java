package com.handigital.talenthiring.candidateservice.controller;

import com.handigital.talenthiring.candidateservice.client.audit.AuditClient;
import com.handigital.talenthiring.candidateservice.client.audit.AuditEventPayload;
import com.handigital.talenthiring.candidateservice.dto.ApiResponse;
import com.handigital.talenthiring.candidateservice.dto.request.CandidateCreateRequest;
import com.handigital.talenthiring.candidateservice.dto.request.CandidateUpdateRequest;
import com.handigital.talenthiring.candidateservice.dto.request.SingleCandidateTransferRequest;
import com.handigital.talenthiring.candidateservice.dto.response.CandidateResponse;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.exception.DuplicateCandidateException;
import com.handigital.talenthiring.candidateservice.exception.InvalidRecruiterTransferException;
import com.handigital.talenthiring.candidateservice.mapper.CandidateDtoMapper;
import com.handigital.talenthiring.candidateservice.security.AuthenticatedUser;
import com.handigital.talenthiring.candidateservice.security.CurrentRequestTokenResolver;
import com.handigital.talenthiring.candidateservice.service.CandidateResumeMigrationService;
import com.handigital.talenthiring.candidateservice.service.CandidateService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CandidateAuditControllerTest {

    @Mock
    private CandidateService candidateService;

    @Mock
    private CandidateDtoMapper candidateDtoMapper;

    @Mock
    private CurrentRequestTokenResolver tokenResolver;

    @Mock
    private CandidateResumeMigrationService resumeMigrationService;

    @Mock
    private AuditClient auditClient;

    private CandidateController controller;

    private final AuthenticatedUser principal = new AuthenticatedUser(
            25, "recruiter@example.com", "RECRUITER", "tenant-cand-test", Set.of("candidate.create", "candidate.edit", "candidate.delete")
    );

    @BeforeEach
    void setUp() {
        controller = new CandidateController(
                candidateService,
                candidateDtoMapper,
                tokenResolver,
                resumeMigrationService,
                auditClient
        );
    }

    @Test
    void createCandidate_emitsCandidateCreatedAuditEvent() {
        CandidateCreateRequest request = new CandidateCreateRequest();
        Candidate cand = new Candidate();
        cand.setId(101);
        cand.setName("John Doe");
        cand.setEmail("john@example.com");

        when(candidateDtoMapper.toCandidate(any(), eq("tenant-cand-test"))).thenReturn(cand);
        when(candidateService.create(any(), any(), any())).thenReturn(cand);
        when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("bearer-token"));

        ResponseEntity<ApiResponse<CandidateResponse>> response = controller.create(request, "tenant-cand-test", principal);

        assertEquals(201, response.getStatusCode().value());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("CANDIDATE_CREATED", payload.action());
        assertEquals("CANDIDATE", payload.module());
        assertEquals("candidate", payload.entityType());
        assertEquals("101", payload.entityId());
        assertEquals("tenant-cand-test", payload.tenantId());
        assertEquals(25, payload.actorId());
        assertEquals("John Doe", payload.newValue());
    }

    @Test
    void createCandidate_whenDuplicate_emitsFailedAuditEventAndRethrows() {
        CandidateCreateRequest request = new CandidateCreateRequest();
        request.setEmail("john.doe@example.com");
        Candidate cand = new Candidate();
        cand.setEmail("john.doe@example.com");

        when(candidateDtoMapper.toCandidate(any(), eq("tenant-cand-test"))).thenReturn(cand);
        when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("bearer-token"));
        when(candidateService.create(any(), any(), any()))
                .thenThrow(new DuplicateCandidateException("john.doe@example.com"));

        assertThrows(DuplicateCandidateException.class, () -> controller.create(request, "tenant-cand-test", principal));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("CANDIDATE_CREATION_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals("CANDIDATE", payload.module());
        assertEquals("candidate", payload.entityType());
        assertEquals("tenant-cand-test", payload.tenantId());
        assertEquals(25, payload.actorId());
        assertEquals("recruiter@example.com", payload.actorName());
        assertNotNull(payload.reason());
        // Verify email masking: full email is not exposed in clear text
        assertTrue(payload.reason().contains("j***e@example.com"));
    }

    @Test
    void updateCandidate_whenDuplicate_emitsFailedAuditEventAndRethrows() {
        CandidateUpdateRequest request = new CandidateUpdateRequest();
        request.setEmail("existing@example.com");
        Candidate existingCand = new Candidate();
        existingCand.setId(101);
        existingCand.setEmail("current@example.com");

        when(candidateService.getById(eq(101), eq("tenant-cand-test"))).thenReturn(existingCand);
        when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("bearer-token"));
        when(candidateService.update(any(), eq("tenant-cand-test"), any(), any()))
                .thenThrow(new DuplicateCandidateException("existing@example.com"));

        assertThrows(DuplicateCandidateException.class, () -> controller.update(101, request, "tenant-cand-test", principal));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("CANDIDATE_UPDATE_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals("candidate", payload.entityType());
        assertEquals("101", payload.entityId());
        assertEquals("tenant-cand-test", payload.tenantId());
        assertEquals(25, payload.actorId());
        assertTrue(payload.reason().contains("e***g@example.com"));
    }

    @Test
    void transferCandidate_whenInvalidRecruiter_emitsFailedAuditEventAndRethrows() {
        SingleCandidateTransferRequest request = new SingleCandidateTransferRequest();
        request.setRecruiter("same_recruiter");

        when(candidateService.transferSingle(eq(101), eq("same_recruiter"), eq("tenant-cand-test")))
                .thenThrow(new InvalidRecruiterTransferException("Source and target recruiters must be different"));

        assertThrows(InvalidRecruiterTransferException.class,
                () -> controller.transferCandidate(101, request, "tenant-cand-test", principal));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("CANDIDATE_TRANSFER_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals("candidate", payload.entityType());
        assertEquals("101", payload.entityId());
        assertEquals("same_recruiter", payload.newValue());
        assertEquals("Source and target recruiters must be different", payload.reason());
    }

    @Test
    void deleteCandidate_emitsCandidateDeletedAuditEvent() {
        when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("bearer-token"));

        ResponseEntity<Void> response = controller.deleteCandidate(101, "tenant-cand-test", principal);

        assertEquals(204, response.getStatusCode().value());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("CANDIDATE_DELETED", payload.action());
        assertEquals("101", payload.entityId());
        assertEquals("tenant-cand-test", payload.tenantId());
    }
}
