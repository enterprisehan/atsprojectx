package com.handigital.talenthiring.jobservice.service;

import com.handigital.talenthiring.jobservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.jobservice.client.AuthUserLookupClient;
import com.handigital.talenthiring.jobservice.client.JobPipelineSummary;
import com.handigital.talenthiring.jobservice.dto.RequirementReportRow;
import com.handigital.talenthiring.jobservice.entity.Job;
import com.handigital.talenthiring.jobservice.entity.JobRecruiter;
import com.handigital.talenthiring.jobservice.entity.JobStatus;
import com.handigital.talenthiring.jobservice.exception.DownstreamDataUnavailableException;
import com.handigital.talenthiring.jobservice.repository.JobRecruiterRepository;
import com.handigital.talenthiring.jobservice.repository.JobRepository;
import com.handigital.talenthiring.jobservice.security.CurrentRequestTokenResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RequirementsReportServiceTest {

    private static final String TENANT = "report-tenant";
    private static final String BEARER = "Bearer caller-token";

    private JobRepository jobRepository;
    private JobRecruiterRepository jobRecruiterRepository;
    private ApplicationServiceClient applicationServiceClient;
    private AuthUserLookupClient authUserLookupClient;
    private CurrentRequestTokenResolver tokenResolver;
    private RequirementsReportService service;

    private final UUID jobA = UUID.randomUUID();
    private final UUID jobB = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        jobRepository = mock(JobRepository.class);
        jobRecruiterRepository = mock(JobRecruiterRepository.class);
        applicationServiceClient = mock(ApplicationServiceClient.class);
        authUserLookupClient = mock(AuthUserLookupClient.class);
        tokenResolver = mock(CurrentRequestTokenResolver.class);
        when(tokenResolver.currentBearerToken()).thenReturn(Optional.of(BEARER));
        service = new RequirementsReportService(jobRepository, jobRecruiterRepository,
                applicationServiceClient, authUserLookupClient, tokenResolver);
    }

    @Test
    void combinesJobOwnersAndCountsIntoOneRowPerJob_inRepositoryOrder() {
        Job a = job(jobA, "Process Associate", 5, 1, JobStatus.ACTIVE, 3, "2026-09-30T23:30:00+05:30");
        Job b = job(jobB, "QA Lead", null, 1, JobStatus.HOLD, 1, "2026-09-01T10:00:00Z");
        when(jobRepository.findByTenantIdOrderByUpdatedAtDescIdAsc(TENANT)).thenReturn(List.of(a, b));
        when(jobRecruiterRepository.findByTenantIdOrderByAssignedAtAsc(TENANT)).thenReturn(List.of(
                new JobRecruiter(TENANT, jobA, 22, 1), new JobRecruiter(TENANT, jobA, 21, 1)));
        when(applicationServiceClient.jobPipelineSummaries(BEARER)).thenReturn(List.of(
                new JobPipelineSummary(jobA, 8, 2, 3, 3, 2)));
        when(authUserLookupClient.findNames(anyCollection(), eq(BEARER))).thenReturn(Map.of(
                1, "Vikram S", 5, "Meera Iyer", 21, "Asha Rao", 22, "Ravi Kumar"));

        List<RequirementReportRow> rows = service.buildAll(TENANT);

        assertThat(rows).extracting(RequirementReportRow::id).containsExactly(jobA, jobB);
        RequirementReportRow first = rows.get(0);
        assertThat(first.role()).isEqualTo("Process Associate");
        assertThat(first.client()).isEqualTo("Han Digital");
        assertThat(first.department()).isEqualTo("Annotation");
        assertThat(first.hiringManager()).isEqualTo("Meera Iyer");
        assertThat(first.recruiter()).isEqualTo("Ravi Kumar, Asha Rao");
        assertThat(first.postedBy()).isEqualTo("Vikram S");
        assertThat(first.jobStatus()).isEqualTo("ACTIVE");
        assertThat(first.noOfPositions()).isEqualTo(3);
        assertThat(first.dateCreated()).isEqualTo("2026-09-30");
        assertThat(first.candidates()).isEqualTo(8);
        assertThat(first.inPipeline()).isEqualTo(2);
        assertThat(first.progressed()).isEqualTo(3);
        assertThat(first.rejected()).isEqualTo(3);
        assertThat(first.hired()).isEqualTo(2);
    }

    @Test
    void jobWithoutApplicationsOrAssignments_hasZeroCountsAndBlankOwners() {
        Job b = job(jobB, "QA Lead", null, null, JobStatus.HOLD, 1, "2026-09-01T10:00:00Z");
        when(jobRepository.findByTenantIdOrderByUpdatedAtDescIdAsc(TENANT)).thenReturn(List.of(b));
        when(jobRecruiterRepository.findByTenantIdOrderByAssignedAtAsc(TENANT)).thenReturn(List.of());
        when(applicationServiceClient.jobPipelineSummaries(BEARER)).thenReturn(List.of());

        RequirementReportRow row = service.buildAll(TENANT).get(0);

        assertThat(row.hiringManager()).isEmpty();
        assertThat(row.recruiter()).isEmpty();
        assertThat(row.postedBy()).isEmpty();
        assertThat(List.of(row.candidates(), row.inPipeline(), row.progressed(), row.rejected(), row.hired()))
                .containsOnly(0L);
        // nothing to name -> no auth-service call
        verifyNoInteractions(authUserLookupClient);
    }

    @Test
    void unresolvedIds_fallBackToUserNumber_withoutFailing() {
        Job a = job(jobA, "Process Associate", 5, 1, JobStatus.ACTIVE, 3, "2026-09-30T10:00:00Z");
        when(jobRepository.findByTenantIdOrderByUpdatedAtDescIdAsc(TENANT)).thenReturn(List.of(a));
        when(jobRecruiterRepository.findByTenantIdOrderByAssignedAtAsc(TENANT)).thenReturn(List.of(
                new JobRecruiter(TENANT, jobA, 21, 1), new JobRecruiter(TENANT, jobA, 99, 1)));
        when(applicationServiceClient.jobPipelineSummaries(BEARER)).thenReturn(List.of());
        when(authUserLookupClient.findNames(anyCollection(), eq(BEARER))).thenReturn(Map.of(21, "Asha Rao"));

        RequirementReportRow row = service.buildAll(TENANT).get(0);

        assertThat(row.hiringManager()).isEqualTo("User #5");
        assertThat(row.postedBy()).isEqualTo("User #1");
        assertThat(row.recruiter()).isEqualTo("Asha Rao, User #99");
    }

    @SuppressWarnings("unchecked")
    @Test
    void batchesDownstreamCalls_oneCountsCallAndOneNameLookupForAllJobs() {
        Job a = job(jobA, "A", 5, 1, JobStatus.ACTIVE, 1, "2026-09-30T10:00:00Z");
        Job b = job(jobB, "B", 6, 2, JobStatus.ACTIVE, 1, "2026-09-29T10:00:00Z");
        when(jobRepository.findByTenantIdOrderByUpdatedAtDescIdAsc(TENANT)).thenReturn(List.of(a, b));
        when(jobRecruiterRepository.findByTenantIdOrderByAssignedAtAsc(TENANT)).thenReturn(List.of(
                new JobRecruiter(TENANT, jobA, 21, 1), new JobRecruiter(TENANT, jobB, 21, 1),
                new JobRecruiter(TENANT, jobB, 22, 1)));
        when(applicationServiceClient.jobPipelineSummaries(BEARER)).thenReturn(List.of());
        when(authUserLookupClient.findNames(anyCollection(), eq(BEARER))).thenReturn(Map.of());

        service.buildAll(TENANT);

        verify(applicationServiceClient, times(1)).jobPipelineSummaries(BEARER);
        ArgumentCaptor<Collection<Integer>> ids = ArgumentCaptor.forClass(Collection.class);
        verify(authUserLookupClient, times(1)).findNames(ids.capture(), eq(BEARER));
        assertThat(ids.getValue()).containsExactlyInAnyOrder(1, 2, 5, 6, 21, 22);
        verify(jobRepository).findByTenantIdOrderByUpdatedAtDescIdAsc(TENANT);
        verify(jobRecruiterRepository).findByTenantIdOrderByAssignedAtAsc(TENANT);
    }

    @Test
    void noJobs_returnsEmpty_withoutDownstreamCalls() {
        when(jobRepository.findByTenantIdOrderByUpdatedAtDescIdAsc(TENANT)).thenReturn(List.of());

        assertThat(service.buildAll(TENANT)).isEmpty();
        verifyNoInteractions(applicationServiceClient, authUserLookupClient);
    }

    @Test
    void applicationServiceFailure_failsTheReport() {
        Job a = job(jobA, "A", 5, 1, JobStatus.ACTIVE, 1, "2026-09-30T10:00:00Z");
        when(jobRepository.findByTenantIdOrderByUpdatedAtDescIdAsc(TENANT)).thenReturn(List.of(a));
        when(jobRecruiterRepository.findByTenantIdOrderByAssignedAtAsc(TENANT)).thenReturn(List.of());
        when(applicationServiceClient.jobPipelineSummaries(anyString()))
                .thenThrow(new DownstreamDataUnavailableException("application-service down"));

        assertThrows(DownstreamDataUnavailableException.class, () -> service.buildAll(TENANT));
        verify(authUserLookupClient, never()).findNames(any(), any());
    }

    @Test
    void authServiceFailure_failsTheReport() {
        Job a = job(jobA, "A", 5, 1, JobStatus.ACTIVE, 1, "2026-09-30T10:00:00Z");
        when(jobRepository.findByTenantIdOrderByUpdatedAtDescIdAsc(TENANT)).thenReturn(List.of(a));
        when(jobRecruiterRepository.findByTenantIdOrderByAssignedAtAsc(TENANT)).thenReturn(List.of());
        when(applicationServiceClient.jobPipelineSummaries(BEARER)).thenReturn(List.of());
        when(authUserLookupClient.findNames(anyCollection(), anyString()))
                .thenThrow(new DownstreamDataUnavailableException("auth-service down"));

        assertThrows(DownstreamDataUnavailableException.class, () -> service.buildAll(TENANT));
    }

    @Test
    void missingCallerToken_failsInsteadOfCallingDownstreamAnonymously() {
        Job a = job(jobA, "A", 5, 1, JobStatus.ACTIVE, 1, "2026-09-30T10:00:00Z");
        when(jobRepository.findByTenantIdOrderByUpdatedAtDescIdAsc(TENANT)).thenReturn(List.of(a));
        when(jobRecruiterRepository.findByTenantIdOrderByAssignedAtAsc(TENANT)).thenReturn(List.of());
        when(tokenResolver.currentBearerToken()).thenReturn(Optional.empty());

        assertThrows(DownstreamDataUnavailableException.class, () -> service.buildAll(TENANT));
        verifyNoInteractions(applicationServiceClient, authUserLookupClient);
    }

    private static Job job(UUID id, String title, Integer hmId, Integer createdBy, JobStatus status,
                           Integer positions, String createdAt) {
        Job job = mock(Job.class);
        when(job.getId()).thenReturn(id);
        when(job.getTitle()).thenReturn(title);
        when(job.getClient()).thenReturn("Han Digital");
        when(job.getDepartment()).thenReturn("Annotation");
        when(job.getHiringManagerUserId()).thenReturn(hmId);
        when(job.getCreatedByUserId()).thenReturn(createdBy);
        when(job.getStatus()).thenReturn(status);
        when(job.getNumberOfPositions()).thenReturn(positions);
        when(job.getCreatedAt()).thenReturn(OffsetDateTime.parse(createdAt));
        return job;
    }
}
