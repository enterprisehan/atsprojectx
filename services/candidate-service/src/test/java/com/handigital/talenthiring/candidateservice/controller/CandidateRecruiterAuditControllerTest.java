package com.handigital.talenthiring.candidateservice.controller;

import com.handigital.talenthiring.candidateservice.client.audit.AuditClient;
import com.handigital.talenthiring.candidateservice.client.audit.AuditEventPayload;
import com.handigital.talenthiring.candidateservice.dto.request.CandidateTransferRequest;
import com.handigital.talenthiring.candidateservice.exception.InvalidRecruiterTransferException;
import com.handigital.talenthiring.candidateservice.security.AuthenticatedUser;
import com.handigital.talenthiring.candidateservice.service.CandidateService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CandidateRecruiterAuditControllerTest {

    @Mock
    private CandidateService candidateService;

    @Mock
    private AuditClient auditClient;

    private CandidateRecruiterController controller;

    private final AuthenticatedUser principal = new AuthenticatedUser(
            25, "recruiter@example.com", "RECRUITER", "tenant-cand-test", Set.of("candidate.edit")
    );

    @BeforeEach
    void setUp() {
        controller = new CandidateRecruiterController(candidateService, auditClient);
    }

    @Test
    void transferCandidates_whenSameRecruiter_emitsFailedAuditEventAndRethrows() {
        CandidateTransferRequest request = new CandidateTransferRequest();
        request.setFromRecruiter("recruiter_a");
        request.setToRecruiter("recruiter_a");
        request.setIds(List.of(1, 2, 3));

        when(candidateService.transfer(eq("tenant-cand-test"), eq("recruiter_a"), eq("recruiter_a"), any()))
                .thenThrow(new InvalidRecruiterTransferException("Source and target recruiters must be different"));

        assertThrows(InvalidRecruiterTransferException.class,
                () -> controller.transferCandidates(request, "tenant-cand-test", principal));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("CANDIDATE_TRANSFER_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals("candidate", payload.entityType());
        assertEquals("recruiter_a", payload.previousValue());
        assertEquals("recruiter_a", payload.newValue());
        assertEquals("tenant-cand-test", payload.tenantId());
        assertEquals(25, payload.actorId());
        assertEquals("Source and target recruiters must be different", payload.reason());
    }
}

