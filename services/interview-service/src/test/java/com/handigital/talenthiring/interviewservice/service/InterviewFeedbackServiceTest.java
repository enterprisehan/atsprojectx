package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.client.JobServiceClient;
import com.handigital.talenthiring.interviewservice.dto.FeedbackResponse;
import com.handigital.talenthiring.interviewservice.dto.SubmitFeedbackRequest;
import com.handigital.talenthiring.interviewservice.entity.HiringRecommendation;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewFeedback;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.repository.InterviewAttendeeRepository;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.AuthenticatedUser;
import com.handigital.talenthiring.interviewservice.security.CurrentRequestTokenResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InterviewFeedbackServiceTest {

    private InterviewRepository interviewRepository;
    private InterviewAttendeeRepository attendeeRepository;
    private InterviewFeedbackCoordinator feedbackCoordinator;
    private CurrentRequestTokenResolver tokenResolver;
    private InterviewFeedbackService feedbackService;

    @BeforeEach
    void setUp() {
        interviewRepository = Mockito.mock(InterviewRepository.class);
        attendeeRepository = Mockito.mock(InterviewAttendeeRepository.class);
        feedbackCoordinator = Mockito.mock(InterviewFeedbackCoordinator.class);
        tokenResolver = Mockito.mock(CurrentRequestTokenResolver.class);

        feedbackService = new InterviewFeedbackService(
                interviewRepository,
                attendeeRepository,
                feedbackCoordinator,
                Mockito.mock(JobServiceClient.class),
                Mockito.mock(UnboundAttendeeConfirmation.class),
                tokenResolver
        );
    }

    @Test
    void submitFeedback_savesThroughTheCoordinator_andNeedsNoCallerToken() {
        UUID interviewId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();
        String tenantId = "tenant-1";

        Interview interview = new Interview(
                tenantId,
                applicationId,
                101,
                UUID.randomUUID(),
                5,
                "Technical Round",
                "L1 Interview",
                InterviewMode.ONLINE,
                OffsetDateTime.now(ZoneOffset.UTC),
                OffsetDateTime.now(ZoneOffset.UTC).plusHours(1)
        );

        when(interviewRepository.findByIdAndTenantId(interviewId, tenantId)).thenReturn(Optional.of(interview));
        ReflectionTestUtils.setField(interview, "id", interviewId);
        interview.addAttendee("ivan@example.com", 5);
        when(attendeeRepository.findAllByTenantIdAndInterview_Id(tenantId, interviewId)).thenReturn(interview.getAttendees());
        when(feedbackCoordinator.findExisting(tenantId, interviewId, 5)).thenReturn(Optional.empty());

        InterviewFeedback saved = new InterviewFeedback(
                tenantId,
                interviewId,
                applicationId,
                101,
                5,
                5,
                4,
                5,
                "Strong coding",
                "Needs SQL depth",
                "Recommended for hire",
                HiringRecommendation.STRONG_HIRE,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        saved.markSyncStatus(null, "NOT_APPLICABLE");
        when(feedbackCoordinator.persistFeedbackAndClosePanel(any(), any())).thenReturn(saved);

        AuthenticatedUser actor = new AuthenticatedUser(
                5,
                "ivan",
                "INTERVIEWER",
                tenantId,
                Set.of("interview.feedback"),
                null,
                "ivan@example.com"
        );

        SubmitFeedbackRequest request = new SubmitFeedbackRequest(
                5,
                4,
                5,
                "Strong coding",
                "Needs SQL depth",
                "Recommended for hire",
                HiringRecommendation.STRONG_HIRE
        );

        FeedbackResponse response = feedbackService.submitFeedback(interviewId, request, actor);

        assertEquals(HiringRecommendation.STRONG_HIRE, response.recommendation());
        assertEquals("NOT_APPLICABLE", response.syncStatus());
        verify(feedbackCoordinator).persistFeedbackAndClosePanel(any(), any());
        verifyNoInteractions(tokenResolver);
    }
}
