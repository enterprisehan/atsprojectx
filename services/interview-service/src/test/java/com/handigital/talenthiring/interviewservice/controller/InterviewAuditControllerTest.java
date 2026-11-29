package com.handigital.talenthiring.interviewservice.controller;

import com.handigital.talenthiring.interviewservice.client.audit.AuditClient;
import com.handigital.talenthiring.interviewservice.client.audit.AuditEventPayload;
import com.handigital.talenthiring.interviewservice.dto.ApiResponse;
import com.handigital.talenthiring.interviewservice.dto.CreateInterviewRequest;
import com.handigital.talenthiring.interviewservice.dto.FeedbackResponse;
import com.handigital.talenthiring.interviewservice.dto.InterviewResponse;
import com.handigital.talenthiring.interviewservice.dto.RescheduleInterviewRequest;
import com.handigital.talenthiring.interviewservice.dto.SubmitFeedbackRequest;
import com.handigital.talenthiring.interviewservice.entity.HiringRecommendation;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.entity.InterviewStatus;
import com.handigital.talenthiring.interviewservice.exception.InvalidCancellationException;
import com.handigital.talenthiring.interviewservice.exception.InvalidInterviewRequestException;
import com.handigital.talenthiring.interviewservice.exception.InvalidScheduleException;
import com.handigital.talenthiring.interviewservice.security.AuthenticatedUser;
import com.handigital.talenthiring.interviewservice.service.InterviewFeedbackService;
import com.handigital.talenthiring.interviewservice.service.InterviewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InterviewAuditControllerTest {

    @Mock
    private InterviewService interviewService;

    @Mock
    private InterviewFeedbackService interviewFeedbackService;

    @Mock
    private AuditClient auditClient;

    private InterviewController controller;

    private final AuthenticatedUser principal = new AuthenticatedUser(
            12, "recruiter@example.com", "STAFF", "tenant-interview-test", Set.of("interview.schedule", "interview.feedback")
    );

    @BeforeEach
    void setUp() {
        controller = new InterviewController(interviewService, interviewFeedbackService, auditClient);
    }

    @Test
    void createInterview_emitsInterviewScheduledAuditEvent() {
        UUID interviewId = UUID.randomUUID();
        CreateInterviewRequest request = new CreateInterviewRequest();
        InterviewResponse mockResponse = new InterviewResponse(
                interviewId, UUID.randomUUID(), 10, UUID.randomUUID(), 12, "Technical Round",
                "Technical Round 1", InterviewMode.ONLINE, OffsetDateTime.now(), OffsetDateTime.now().plusHours(1),
                "Meet", "https://meet.test", "instructions", InterviewStatus.SCHEDULED, null, null,
                List.of(), OffsetDateTime.now(), OffsetDateTime.now(), false, null, null
        );

        when(interviewService.create(any(), eq(principal))).thenReturn(mockResponse);

        ResponseEntity<ApiResponse<InterviewResponse>> response = controller.create(request, principal);

        assertEquals(201, response.getStatusCode().value());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("INTERVIEW_SCHEDULED", payload.action());
        assertEquals("INTERVIEW", payload.module());
        assertEquals("interview", payload.entityType());
        assertEquals(interviewId.toString(), payload.entityId());
        assertEquals("tenant-interview-test", payload.tenantId());
        assertEquals(12, payload.actorId());
        assertEquals("Technical Round 1", payload.newValue());
    }

    @Test
    void createInterview_whenInvalidSchedule_emitsFailedAuditEventAndThrows() {
        CreateInterviewRequest request = new CreateInterviewRequest();
        when(interviewService.create(any(), eq(principal)))
                .thenThrow(new InvalidScheduleException("The interview must end after it starts."));

        assertThrows(InvalidScheduleException.class, () -> controller.create(request, principal));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("INTERVIEW_SCHEDULING_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals("INTERVIEW", payload.module());
        assertEquals("interview", payload.entityType());
        assertEquals("tenant-interview-test", payload.tenantId());
        assertEquals(12, payload.actorId());
    }

    @Test
    void createInterview_whenInvalidRequest_emitsFailedAuditEventAndThrows() {
        CreateInterviewRequest request = new CreateInterviewRequest();
        when(interviewService.create(any(), eq(principal)))
                .thenThrow(new InvalidInterviewRequestException("location applies only to OFFLINE interviews"));

        assertThrows(InvalidInterviewRequestException.class, () -> controller.create(request, principal));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("INTERVIEW_SCHEDULING_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
    }

    @Test
    void cancelInterview_emitsInterviewCancelledAuditEvent() {
        UUID interviewId = UUID.randomUUID();
        InterviewResponse mockResponse = new InterviewResponse(
                interviewId, UUID.randomUUID(), 10, UUID.randomUUID(), 12, "Technical Round",
                "Technical Round 1", InterviewMode.ONLINE, OffsetDateTime.now(), OffsetDateTime.now().plusHours(1),
                "Meet", "https://meet.test", "instructions", InterviewStatus.CANCELLED, OffsetDateTime.now(), "Candidate unwell",
                List.of(), OffsetDateTime.now(), OffsetDateTime.now(), false, null, null
        );

        when(interviewService.cancel(eq(interviewId), eq("Candidate unwell"), eq(principal))).thenReturn(mockResponse);

        ApiResponse<InterviewResponse> response = controller.cancel(interviewId, "Candidate unwell", principal);

        assertEquals("success", response.status());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("INTERVIEW_CANCELLED", payload.action());
        assertEquals(interviewId.toString(), payload.entityId());
        assertEquals("Candidate unwell", payload.reason());
    }

    @Test
    void cancelInterview_whenAlreadyCancelled_emitsFailedAuditEventAndThrows() {
        UUID interviewId = UUID.randomUUID();
        when(interviewService.cancel(eq(interviewId), eq("No longer needed"), eq(principal)))
                .thenThrow(new InvalidCancellationException("This interview is already cancelled."));

        assertThrows(InvalidCancellationException.class, () -> controller.cancel(interviewId, "No longer needed", principal));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("INTERVIEW_CANCELLATION_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals(interviewId.toString(), payload.entityId());
    }

    @Test
    void rescheduleInterview_whenCancelled_emitsFailedAuditEventAndThrows() {
        UUID interviewId = UUID.randomUUID();
        RescheduleInterviewRequest request = new RescheduleInterviewRequest();
        when(interviewService.reschedule(eq(interviewId), any(), eq(principal)))
                .thenThrow(new InvalidCancellationException("Cannot reschedule a cancelled interview."));

        assertThrows(InvalidCancellationException.class, () -> controller.reschedule(interviewId, request, principal));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("INTERVIEW_RESCHEDULE_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals(interviewId.toString(), payload.entityId());
    }

    @Test
    void submitFeedback_emitsInterviewFeedbackSubmittedAuditEvent() {
        UUID interviewId = UUID.randomUUID();
        SubmitFeedbackRequest request = new SubmitFeedbackRequest(
                5, 5, 5, "Strong coding", "None", "Great candidate", HiringRecommendation.STRONG_HIRE
        );
        FeedbackResponse mockResponse = new FeedbackResponse(
                UUID.randomUUID(), "tenant-interview-test", interviewId, UUID.randomUUID(), 10, 12, null,
                5, 5, 5, "Strong coding", "None", "Great candidate", HiringRecommendation.STRONG_HIRE,
                OffsetDateTime.now(), OffsetDateTime.now(), true, "SYNCHRONIZED"
        );

        when(interviewFeedbackService.submitFeedback(eq(interviewId), any(), eq(principal))).thenReturn(mockResponse);

        ResponseEntity<ApiResponse<FeedbackResponse>> response = controller.submitFeedback(interviewId, request, principal);

        assertEquals(201, response.getStatusCode().value());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("INTERVIEW_FEEDBACK_SUBMITTED", payload.action());
        assertEquals(interviewId.toString(), payload.entityId());
        assertEquals("STRONG_HIRE", payload.newValue());
    }
}
