package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.interviewservice.dto.InterviewResponse;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.mapper.InterviewMapper;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.AuthenticatedUser;
import com.handigital.talenthiring.interviewservice.security.CurrentRequestTokenResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CandidateInterviewPortalUnitTest {

    @Mock
    private InterviewRepository interviewRepository;
    @Mock
    private ApplicationServiceClient applicationServiceClient;
    @Mock
    private CurrentRequestTokenResolver tokenResolver;
    @Mock
    private InterviewMapper interviewMapper;

    private InterviewService interviewService;
    private AuthenticatedUser candidateUser;

    private final String tenantId = "default";
    private final UUID applicationId = UUID.randomUUID();
    private final UUID interviewId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        interviewService = new InterviewService(
                interviewRepository,
                applicationServiceClient,
                tokenResolver,
                interviewMapper
        );
        candidateUser = new AuthenticatedUser(
                101,
                "akash@example.com",
                "CANDIDATE",
                tenantId,
                Set.of("candidate_portal.view"),
                101
        );
        lenient().when(interviewMapper.toResponse(any(Interview.class))).thenAnswer(inv -> {
            Interview iv = inv.getArgument(0);
            return new InterviewResponse(
                    interviewId,
                    iv.getApplicationId(),
                    iv.getCandidateId(),
                    iv.getJobId(),
                    iv.getCreatorUserId(),
                    iv.getSubject(),
                    iv.getRound(),
                    iv.getMode(),
                    iv.getScheduledAt(),
                    iv.getEndAt(),
                    iv.getLocation(),
                    iv.getJoinUrl(),
                    iv.getInstructions(),
                    iv.getStatus(),
                    iv.getCancelledAt(),
                    iv.getCancellationReason(),
                    List.of(),
                    OffsetDateTime.now(InterviewService.PROJECT_ZONE),
                    OffsetDateTime.now(InterviewService.PROJECT_ZONE)
            );
        });
    }

    private Interview createTestInterview(Integer candId) {
        Interview interview = new Interview(
                tenantId,
                applicationId,
                candId,
                UUID.randomUUID(),
                1,
                "L1 Technical Discussion",
                "L1 Interview",
                InterviewMode.ONLINE,
                OffsetDateTime.now(InterviewService.PROJECT_ZONE).plusDays(2),
                OffsetDateTime.now(InterviewService.PROJECT_ZONE).plusDays(2).plusHours(1)
        );
        interview.setJoinUrl("https://meet.google.com/abc-defg-hij");
        interview.setInstructions("Please have your IDE ready for live coding.");
        return interview;
    }

    @Test
    void getMyInterviewsForApplication_returnsInterviews_whenMatchingCandidateId() {
        Interview iv = createTestInterview(101);
        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(List.of(iv));

        List<InterviewResponse> responses = interviewService.getMyInterviewsForApplication(applicationId, candidateUser);

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).subject()).isEqualTo("L1 Technical Discussion");
        assertThat(responses.get(0).joinUrl()).isEqualTo("https://meet.google.com/abc-defg-hij");
    }

    @Test
    void getMyInterviewsForApplication_filtersOutOtherCandidateInterviews() {
        Interview otherCandidateIv = createTestInterview(999);
        when(interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId))
                .thenReturn(List.of(otherCandidateIv));

        List<InterviewResponse> responses = interviewService.getMyInterviewsForApplication(applicationId, candidateUser);

        assertThat(responses).isEmpty();
    }

    @Test
    void getMyInterviewsForApplication_throwsAccessDenied_whenUserNotBoundCandidate() {
        AuthenticatedUser staffUser = new AuthenticatedUser(
                1,
                "staff@example.com",
                "EMPLOYEE",
                tenantId,
                Set.of("interview.schedule")
        );

        assertThatThrownBy(() -> interviewService.getMyInterviewsForApplication(applicationId, staffUser))
                .isInstanceOf(AccessDeniedException.class);
    }
}
