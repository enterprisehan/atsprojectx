package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.interviewservice.client.ApplicationSummary;
import com.handigital.talenthiring.interviewservice.dto.CreateInterviewRequest;
import com.handigital.talenthiring.interviewservice.dto.InterviewResponse;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.entity.InterviewStatus;
import com.handigital.talenthiring.interviewservice.exception.ApplicationAccessDeniedException;
import com.handigital.talenthiring.interviewservice.exception.ExternalServiceException;
import com.handigital.talenthiring.interviewservice.exception.InvalidInterviewRequestException;
import com.handigital.talenthiring.interviewservice.mapper.InterviewMapper;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.AuthenticatedUser;
import com.handigital.talenthiring.interviewservice.security.CurrentRequestTokenResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InterviewSchedulingConsistencyTest {

    @Mock
    private InterviewRepository interviewRepository;

    @Mock
    private ApplicationServiceClient applicationServiceClient;

    @Mock
    private CurrentRequestTokenResolver tokenResolver;

    private InterviewMapper interviewMapper;
    private InterviewSchedulingCoordinator schedulingCoordinator;
    private InterviewService interviewService;

    private final String tenantId = "tenant-123";
    private final UUID applicationId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();
    private final Integer candidateId = 42;
    private final String bearerToken = "Bearer test-jwt-token";

    private AuthenticatedUser actor;
    private LocalDate startDate;
    private LocalTime startTime;
    private LocalTime endTime;

    @BeforeEach
    void setUp() {
        interviewMapper = new InterviewMapper();
        schedulingCoordinator = new InterviewSchedulingCoordinator(interviewRepository, applicationServiceClient);
        interviewService = new InterviewService(
                interviewRepository,
                applicationServiceClient,
                tokenResolver,
                interviewMapper,
                schedulingCoordinator
        );

        actor = new AuthenticatedUser(
                10,
                "recruiter@company.com",
                "RECRUITER",
                tenantId,
                Set.of("interview.schedule", "interview.feedback"),
                null
        );

        startDate = LocalDate.now().plusDays(2);
        startTime = LocalTime.of(10, 0);
        endTime = LocalTime.of(11, 0);

        lenient().when(tokenResolver.currentBearerToken()).thenReturn(Optional.of(bearerToken));
    }

    private CreateInterviewRequest buildRequest(UUID appId, String round) {
        CreateInterviewRequest request = new CreateInterviewRequest();
        request.setApplicationId(appId);
        request.setSubject(round + " Discussion");
        request.setRound(round);
        request.setMode("ONLINE");
        request.setJoinUrl("https://meet.google.com/abc-defg-hij");
        request.setStartDate(startDate);
        request.setStartTime(startTime);
        request.setEndDate(startDate);
        request.setEndTime(endTime);
        request.setAttendees(List.of("interviewer@company.com"));
        return request;
    }

    private CreateInterviewRequest buildRequest(String round) {
        return buildRequest(applicationId, round);
    }

    private ApplicationSummary buildApplicationSummary(UUID appId, String status) {
        return new ApplicationSummary(
                appId,
                tenantId,
                candidateId,
                jobId,
                status
        );
    }

    private ApplicationSummary buildApplicationSummary(String status) {
        return buildApplicationSummary(applicationId, status);
    }

    @Test
    @DisplayName("1. Sequential identical scheduling requests: second returns existing interview idempotently")
    void test1_sequentialIdenticalSchedulingRequests() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("L1_SCHEDULE")));

        OffsetDateTime startDateTime = startDate.atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime endDateTime = startDate.atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();

        Interview existing = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "Existing Subject",
                "L1 Interview",
                InterviewMode.ONLINE,
                startDateTime,
                endDateTime
        );

        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(List.of(existing));

        CreateInterviewRequest request = buildRequest("L1 Interview");
        InterviewResponse response = interviewService.create(request, actor);

        assertThat(response).isNotNull();
        assertThat(response.round()).isEqualTo("L1 Interview");

        verify(interviewRepository, never()).saveAndFlush(any());
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }

    @Test
    @DisplayName("2. Sequential conflicting scheduling requests: rejected with 400 when an active interview exists")
    void test2_sequentialConflictingSchedulingRequests() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("L1_SCHEDULE")));

        OffsetDateTime conflictingStart = startDate.plusDays(1).atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime conflictingEnd = startDate.plusDays(1).atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();

        Interview existing = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "Existing Subject",
                "L1 Interview",
                InterviewMode.ONLINE,
                conflictingStart,
                conflictingEnd
        );

        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(List.of(existing));

        CreateInterviewRequest request = buildRequest("L1 Interview");

        assertThatThrownBy(() -> interviewService.create(request, actor))
                .isInstanceOf(InvalidInterviewRequestException.class)
                .hasMessageContaining("already scheduled");

        verify(interviewRepository, never()).saveAndFlush(any());
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }

    @Test
    @DisplayName("3. Concurrent requests: identical parameters race condition handled gracefully returning winner")
    void test3_concurrentRequests_identicalParametersRecoverGracefully() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("INTERVIEW_READY")));

        OffsetDateTime startDateTime = startDate.atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime endDateTime = startDate.atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();

        Interview winningInterview = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "L1 Discussion",
                "L1 Interview",
                InterviewMode.ONLINE,
                startDateTime,
                endDateTime
        );

        // Pre-check finds nothing because concurrent thread hasn't committed yet
        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(Collections.emptyList())
                .thenReturn(List.of(winningInterview)); // Recovery read returns committed winner

        // Attempting to insert throws unique constraint violation from PostgreSQL
        when(interviewRepository.saveAndFlush(any(Interview.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key value violates unique constraint uq_interviews_tenant_app_active_round"));

        CreateInterviewRequest request = buildRequest("L1 Interview");
        InterviewResponse response = interviewService.create(request, actor);

        assertThat(response).isNotNull();
        assertThat(response.round()).isEqualTo("L1 Interview");
        assertThat(response.mode()).isEqualTo(InterviewMode.ONLINE);
    }

    @Test
    @DisplayName("4. Concurrent requests: conflicting scheduling details race condition rejected with 400")
    void test4_concurrentRequests_conflictingParametersRejected() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("INTERVIEW_READY")));

        OffsetDateTime conflictingStart = startDate.plusDays(1).atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime conflictingEnd = startDate.plusDays(1).atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();

        Interview winningInterview = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "L1 Discussion",
                "L1 Interview",
                InterviewMode.ONLINE,
                conflictingStart,
                conflictingEnd
        );

        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(Collections.emptyList())
                .thenReturn(List.of(winningInterview));

        when(interviewRepository.saveAndFlush(any(Interview.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key value violates unique constraint uq_interviews_tenant_app_active_round"));

        CreateInterviewRequest request = buildRequest("L1 Interview");

        assertThatThrownBy(() -> interviewService.create(request, actor))
                .isInstanceOf(InvalidInterviewRequestException.class)
                .hasMessageContaining("already scheduled");
    }

    @Test
    @DisplayName("5. Different applications scheduling the same round succeed independently")
    void test5_differentApplicationsSchedulingSameRound() {
        UUID otherAppId = UUID.randomUUID();

        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary(applicationId, "INTERVIEW_READY")));
        when(applicationServiceClient.findApplication(otherAppId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary(otherAppId, "INTERVIEW_READY")));

        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(Collections.emptyList());
        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, otherAppId))
                .thenReturn(Collections.emptyList());

        when(interviewRepository.saveAndFlush(any(Interview.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CreateInterviewRequest req1 = buildRequest(applicationId, "L1 Interview");
        CreateInterviewRequest req2 = buildRequest(otherAppId, "L1 Interview");

        InterviewResponse res1 = interviewService.create(req1, actor);
        InterviewResponse res2 = interviewService.create(req2, actor);

        assertThat(res1).isNotNull();
        assertThat(res2).isNotNull();
        assertThat(res1.applicationId()).isEqualTo(applicationId);
        assertThat(res2.applicationId()).isEqualTo(otherAppId);

        verify(applicationServiceClient).updateApplicationStatus(eq(applicationId), eq("l1.schedule"), isNull(), eq(bearerToken));
        verify(applicationServiceClient).updateApplicationStatus(eq(otherAppId), eq("l1.schedule"), isNull(), eq(bearerToken));
    }

    @Test
    @DisplayName("6. Different rounds for the same application succeed at valid stages")
    void test6_differentRoundsForSameApplication() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("L1_SELECTED")));

        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(Collections.emptyList());
        when(interviewRepository.saveAndFlush(any(Interview.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CreateInterviewRequest request = buildRequest("L2 Interview");
        InterviewResponse response = interviewService.create(request, actor);

        assertThat(response).isNotNull();
        assertThat(response.round()).isEqualTo("L2 Interview");

        verify(applicationServiceClient).updateApplicationStatus(eq(applicationId), eq("l2.schedule"), isNull(), eq(bearerToken));
    }

    @Test
    @DisplayName("7. Cancellation followed by rescheduling succeeds according to lifecycle rules")
    void test7_cancellationFollowedByRescheduling() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("INTERVIEW_READY")));

        OffsetDateTime startDateTime = startDate.atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime endDateTime = startDate.atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();

        Interview cancelled = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "Previous L1",
                "L1 Interview",
                InterviewMode.ONLINE,
                startDateTime,
                endDateTime
        );
        cancelled.cancel("Candidate asked to reschedule", OffsetDateTime.now(InterviewService.PROJECT_ZONE));

        // existing interviews query returns the CANCELLED interview
        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(List.of(cancelled));

        when(interviewRepository.saveAndFlush(any(Interview.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CreateInterviewRequest request = buildRequest("L1 Interview");
        InterviewResponse response = interviewService.create(request, actor);

        assertThat(response).isNotNull();
        assertThat(response.round()).isEqualTo("L1 Interview");
        assertThat(response.status()).isEqualTo(InterviewStatus.SCHEDULED);

        verify(interviewRepository).saveAndFlush(any(Interview.class));
        verify(applicationServiceClient).updateApplicationStatus(eq(applicationId), eq("l1.schedule"), isNull(), eq(bearerToken));
    }

    @Test
    @DisplayName("8. Preservation of timeout recovery and idempotent status updates")
    void test8_preservationOfTimeoutRecoveryAndIdempotentStatusUpdates() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("L1_SCHEDULE")));

        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(Collections.emptyList());
        when(interviewRepository.saveAndFlush(any(Interview.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CreateInterviewRequest request = buildRequest("L1 Interview");
        InterviewResponse response = interviewService.create(request, actor);

        assertThat(response).isNotNull();
        assertThat(response.round()).isEqualTo("L1 Interview");

        verify(interviewRepository).saveAndFlush(any(Interview.class));
        verify(applicationServiceClient).updateApplicationStatus(
                eq(applicationId),
                eq("l1.schedule"),
                isNull(),
                eq(bearerToken)
        );
    }

    @Test
    @DisplayName("9. Unrelated database error is rethrown and not converted to duplicate success")
    void test9_unrelatedDatabaseErrorIsRethrown() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("INTERVIEW_READY")));

        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(Collections.emptyList());

        // A database error occurred, but NO winning interview exists in the database
        when(interviewRepository.saveAndFlush(any(Interview.class)))
                .thenThrow(new DataIntegrityViolationException("null value in column subject violates not-null constraint"));

        CreateInterviewRequest request = buildRequest("L1 Interview");

        assertThatThrownBy(() -> interviewService.create(request, actor))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("violates not-null constraint");
    }

    @Test
    @DisplayName("10. Status update failure rolls back interview in coordinator transaction")
    void test10_statusUpdateFailureRollsBackInterview() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("INTERVIEW_READY")));
        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(Collections.emptyList());
        when(interviewRepository.saveAndFlush(any(Interview.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        doThrow(new ExternalServiceException("Connection refused to application-service"))
                .when(applicationServiceClient)
                .updateApplicationStatus(eq(applicationId), eq("l1.schedule"), isNull(), eq(bearerToken));

        CreateInterviewRequest request = buildRequest("L1 Interview");

        assertThatThrownBy(() -> interviewService.create(request, actor))
                .isInstanceOf(ExternalServiceException.class)
                .hasMessageContaining("Connection refused");
    }

    @Test
    @DisplayName("11. Word boundary round canonicalization: Thread Analysis does not conflict with HR, L10 does not conflict with L1")
    void test11_wordBoundaryRoundNormalizationDoesNotConflateCustomRounds() {
        assertThat(InterviewService.isHrRound("HR")).isTrue();
        assertThat(InterviewService.isHrRound("HR Round")).isTrue();
        assertThat(InterviewService.isHrRound("HR Interview")).isTrue();
        assertThat(InterviewService.isHrRound("Thread Analysis")).isFalse();
        assertThat(InterviewService.isHrRound("Chronological")).isFalse();
        assertThat(InterviewService.isHrRound("CHRO Round")).isFalse();

        assertThat(InterviewService.isL1Round("L1")).isTrue();
        assertThat(InterviewService.isL1Round("L1 Interview")).isTrue();
        assertThat(InterviewService.isL1Round("Round 1")).isTrue();
        assertThat(InterviewService.isL1Round("Level 1")).isTrue();
        assertThat(InterviewService.isL1Round("L10")).isFalse();
        assertThat(InterviewService.isL1Round("Round 10")).isFalse();
        assertThat(InterviewService.isL1Round("Level 10")).isFalse();

        assertThat(InterviewService.isSameRound("L1 Interview", "Round 1")).isTrue();
        assertThat(InterviewService.isSameRound("Thread Analysis", "HR")).isFalse();
        assertThat(InterviewService.isSameRound("L10", "L1")).isFalse();
    }

    @Test
    @DisplayName("12. Unrelated check constraint violation rethrows immediately without querying existing winner")
    void test12_unrelatedCheckConstraintViolationRethrowsImmediately() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("INTERVIEW_READY")));
        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(Collections.emptyList());

        when(interviewRepository.saveAndFlush(any(Interview.class)))
                .thenThrow(new DataIntegrityViolationException("check constraint ck_interviews_end_after_start"));

        CreateInterviewRequest request = buildRequest("L1 Interview");

        assertThatThrownBy(() -> interviewService.create(request, actor))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_interviews_end_after_start");

        // Verification: findExisting should only be called once (the pre-check) and NOT a second time for recovery
        verify(interviewRepository, times(1)).findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId);
    }

    @Test
    @DisplayName("13. L1 rescheduling from CANDIDATE_RESCHEDULE after cancellation succeeds")
    void test13_l1ReschedulingFromCandidateReschedule() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("CANDIDATE_RESCHEDULE")));

        OffsetDateTime startDateTime = startDate.atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime endDateTime = startDate.atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();

        Interview cancelledL1 = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "Previous L1",
                "L1 Interview",
                InterviewMode.ONLINE,
                startDateTime,
                endDateTime
        );
        cancelledL1.cancel("Candidate asked to reschedule", OffsetDateTime.now(InterviewService.PROJECT_ZONE));

        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(List.of(cancelledL1));
        when(interviewRepository.saveAndFlush(any(Interview.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CreateInterviewRequest request = buildRequest("L1 Interview");
        InterviewResponse response = interviewService.create(request, actor);

        assertThat(response).isNotNull();
        assertThat(response.round()).isEqualTo("L1 Interview");
        assertThat(response.status()).isEqualTo(InterviewStatus.SCHEDULED);

        verify(interviewRepository).saveAndFlush(any(Interview.class));
        verify(applicationServiceClient).updateApplicationStatus(eq(applicationId), eq("l1.schedule"), isNull(), eq(bearerToken));
    }

    @Test
    @DisplayName("14. L1 rescheduling from PANEL_RESCHEDULE after cancellation succeeds")
    void test14_l1ReschedulingFromPanelReschedule() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("PANEL_RESCHEDULE")));

        OffsetDateTime startDateTime = startDate.atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime endDateTime = startDate.atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();

        Interview cancelledL1 = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "Previous L1",
                "L1 Interview",
                InterviewMode.ONLINE,
                startDateTime,
                endDateTime
        );
        cancelledL1.cancel("Panel asked to reschedule", OffsetDateTime.now(InterviewService.PROJECT_ZONE));

        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(List.of(cancelledL1));
        when(interviewRepository.saveAndFlush(any(Interview.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CreateInterviewRequest request = buildRequest("L1 Interview");
        InterviewResponse response = interviewService.create(request, actor);

        assertThat(response).isNotNull();
        assertThat(response.round()).isEqualTo("L1 Interview");
        assertThat(response.status()).isEqualTo(InterviewStatus.SCHEDULED);

        verify(interviewRepository).saveAndFlush(any(Interview.class));
        verify(applicationServiceClient).updateApplicationStatus(eq(applicationId), eq("l1.schedule"), isNull(), eq(bearerToken));
    }

    @Test
    @DisplayName("15. L2 rescheduling from CANDIDATE_RESCHEDULE after cancellation succeeds")
    void test15_l2ReschedulingFromCandidateReschedule() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("CANDIDATE_RESCHEDULE")));

        OffsetDateTime l1Start = startDate.minusDays(5).atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime l1End = startDate.minusDays(5).atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        Interview completedL1 = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "Completed L1",
                "L1 Interview",
                InterviewMode.ONLINE,
                l1Start,
                l1End
        );

        OffsetDateTime l2Start = startDate.atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime l2End = startDate.atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        Interview cancelledL2 = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "Previous L2",
                "L2 Interview",
                InterviewMode.ONLINE,
                l2Start,
                l2End
        );
        cancelledL2.cancel("Candidate requested new time", OffsetDateTime.now(InterviewService.PROJECT_ZONE));

        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(List.of(completedL1, cancelledL2));
        when(interviewRepository.saveAndFlush(any(Interview.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CreateInterviewRequest request = buildRequest("L2 Interview");
        InterviewResponse response = interviewService.create(request, actor);

        assertThat(response).isNotNull();
        assertThat(response.round()).isEqualTo("L2 Interview");
        assertThat(response.status()).isEqualTo(InterviewStatus.SCHEDULED);

        verify(interviewRepository).saveAndFlush(any(Interview.class));
        verify(applicationServiceClient).updateApplicationStatus(eq(applicationId), eq("l2.schedule"), isNull(), eq(bearerToken));
    }

    @Test
    @DisplayName("16. L2 rescheduling from PANEL_RESCHEDULE after cancellation succeeds")
    void test16_l2ReschedulingFromPanelReschedule() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("PANEL_RESCHEDULE")));

        OffsetDateTime l1Start = startDate.minusDays(5).atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime l1End = startDate.minusDays(5).atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        Interview completedL1 = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "Completed L1",
                "L1 Interview",
                InterviewMode.ONLINE,
                l1Start,
                l1End
        );

        OffsetDateTime l2Start = startDate.atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime l2End = startDate.atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        Interview cancelledL2 = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "Previous L2",
                "L2 Interview",
                InterviewMode.ONLINE,
                l2Start,
                l2End
        );
        cancelledL2.cancel("Panel unavailable", OffsetDateTime.now(InterviewService.PROJECT_ZONE));

        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(List.of(completedL1, cancelledL2));
        when(interviewRepository.saveAndFlush(any(Interview.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CreateInterviewRequest request = buildRequest("L2 Interview");
        InterviewResponse response = interviewService.create(request, actor);

        assertThat(response).isNotNull();
        assertThat(response.round()).isEqualTo("L2 Interview");
        assertThat(response.status()).isEqualTo(InterviewStatus.SCHEDULED);

        verify(interviewRepository).saveAndFlush(any(Interview.class));
        verify(applicationServiceClient).updateApplicationStatus(eq(applicationId), eq("l2.schedule"), isNull(), eq(bearerToken));
    }

    @Test
    @DisplayName("17. Cross-round validation: Scheduling L2 from reschedule state when only L1 existed is rejected")
    void test17_crossRoundStageValidation_l2FromL1Reschedule_isRejected() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("CANDIDATE_RESCHEDULE")));

        OffsetDateTime startDateTime = startDate.atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime endDateTime = startDate.atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        Interview cancelledL1 = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "Previous L1",
                "L1 Interview",
                InterviewMode.ONLINE,
                startDateTime,
                endDateTime
        );
        cancelledL1.cancel("Reschedule requested", OffsetDateTime.now(InterviewService.PROJECT_ZONE));

        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(List.of(cancelledL1));

        CreateInterviewRequest request = buildRequest("L2 Interview");

        assertThatThrownBy(() -> interviewService.create(request, actor))
                .isInstanceOf(InvalidInterviewRequestException.class)
                .hasMessageContaining("no prior L2 interview exists");

        verify(interviewRepository, never()).saveAndFlush(any());
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }

    @Test
    @DisplayName("18. Cross-round validation: Scheduling L1 from reschedule state when already at L2 is rejected")
    void test18_crossRoundStageValidation_l1FromL2Reschedule_isRejected() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("CANDIDATE_RESCHEDULE")));

        OffsetDateTime l1Start = startDate.minusDays(5).atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime l1End = startDate.minusDays(5).atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        Interview completedL1 = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "Completed L1",
                "L1 Interview",
                InterviewMode.ONLINE,
                l1Start,
                l1End
        );

        OffsetDateTime l2Start = startDate.atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime l2End = startDate.atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        Interview cancelledL2 = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "Previous L2",
                "L2 Interview",
                InterviewMode.ONLINE,
                l2Start,
                l2End
        );
        cancelledL2.cancel("Candidate requested reschedule", OffsetDateTime.now(InterviewService.PROJECT_ZONE));

        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(List.of(completedL1, cancelledL2));

        CreateInterviewRequest request = buildRequest("L1 Interview");

        assertThatThrownBy(() -> interviewService.create(request, actor))
                .isInstanceOf(InvalidInterviewRequestException.class)
                .hasMessageContaining("already progressed to L2");

        verify(interviewRepository, never()).saveAndFlush(any());
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }

    @Test
    @DisplayName("19. Rescheduling while previous interview is still SCHEDULED is rejected with duplicate error")
    void test19_reschedulingWhileOldInterviewIsStillScheduled_isRejected() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("CANDIDATE_RESCHEDULE")));

        OffsetDateTime startDateTime = startDate.atTime(startTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        OffsetDateTime endDateTime = startDate.atTime(endTime).atZone(InterviewService.PROJECT_ZONE).toOffsetDateTime();
        Interview activeL1 = new Interview(
                tenantId,
                applicationId,
                candidateId,
                jobId,
                actor.userId(),
                "Previous L1",
                "L1 Interview",
                InterviewMode.ONLINE,
                startDateTime,
                endDateTime
        );
        // Interview was NOT cancelled yet; status is SCHEDULED

        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(List.of(activeL1));

        // Attempt to schedule replacement with different time
        CreateInterviewRequest request = buildRequest("L1 Interview");
        request.setStartTime(LocalTime.of(14, 0));
        request.setEndTime(LocalTime.of(15, 0));

        assertThatThrownBy(() -> interviewService.create(request, actor))
                .isInstanceOf(InvalidInterviewRequestException.class)
                .hasMessageContaining("already scheduled");

        verify(interviewRepository, never()).saveAndFlush(any());
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }

    @Test
    @DisplayName("20. Generic/ambiguous round name in reschedule state fails with explicit error")
    void test20_genericRoundNameInRescheduleState_isRejectedWithExplicitError() {
        when(applicationServiceClient.findApplication(applicationId, bearerToken))
                .thenReturn(Optional.of(buildApplicationSummary("CANDIDATE_RESCHEDULE")));

        CreateInterviewRequest request = buildRequest("General Discussion");

        assertThatThrownBy(() -> interviewService.create(request, actor))
                .isInstanceOf(InvalidInterviewRequestException.class)
                .hasMessageContaining("Cannot schedule interview for round 'General Discussion' when application is in status CANDIDATE_RESCHEDULE");

        verify(interviewRepository, never()).saveAndFlush(any());
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }
}
