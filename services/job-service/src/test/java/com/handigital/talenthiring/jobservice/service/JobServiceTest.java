package com.handigital.talenthiring.jobservice.service;

import com.handigital.talenthiring.jobservice.client.DocumentServiceClient;
import com.handigital.talenthiring.jobservice.dto.*;
import com.handigital.talenthiring.jobservice.entity.*;
import com.handigital.talenthiring.jobservice.exception.*;
import com.handigital.talenthiring.jobservice.mapper.JobMapper;
import com.handigital.talenthiring.jobservice.repository.JobApprovalHistoryRepository;
import com.handigital.talenthiring.jobservice.repository.JobRecruiterRepository;
import com.handigital.talenthiring.jobservice.repository.JobRepository;
import com.handigital.talenthiring.jobservice.repository.JobStatusHistoryRepository;
import com.handigital.talenthiring.jobservice.repository.JobVersionRepository;
import com.handigital.talenthiring.jobservice.security.CurrentRequestTokenResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class JobServiceTest {

    private JobRepository jobRepository;
    private JobRecruiterRepository jobRecruiterRepository;
    private JobVersionRepository jobVersionRepository;
    private JobApprovalHistoryRepository jobApprovalHistoryRepository;
    private JobStatusHistoryRepository jobStatusHistoryRepository;
    private DocumentServiceClient documentServiceClient;
    private CurrentRequestTokenResolver tokenResolver;

    private JobService jobService;

    @BeforeEach
    void setUp() {

        jobRepository = mock(JobRepository.class);
        jobRecruiterRepository = mock(JobRecruiterRepository.class);
        jobVersionRepository = mock(JobVersionRepository.class);
        jobApprovalHistoryRepository = mock(JobApprovalHistoryRepository.class);
        jobStatusHistoryRepository = mock(JobStatusHistoryRepository.class);
        documentServiceClient = mock(DocumentServiceClient.class);
        tokenResolver = mock(CurrentRequestTokenResolver.class);

        jobService = new JobService(
                jobRepository,
                jobRecruiterRepository,
                jobVersionRepository,
                jobApprovalHistoryRepository,
                jobStatusHistoryRepository,
                new JobMapper(),
                documentServiceClient,
                tokenResolver
        );
    }

    // ---------- creation ----------

    @Test
    void createJob_shouldPersistActiveJobInitialVersionAndCreationHistory() {

        CreateJobRequest request = new CreateJobRequest();
        request.setTitle("Backend Engineer");
        request.setDescription("Build backend services");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.REMOTE);
        request.setNumberOfPositions(2);
        request.setHiringManagerUserId(5);

        when(jobRepository.save(any(Job.class))).thenAnswer(invocation -> invocation.getArgument(0));

        JobResponse response = jobService.createJob(request, "tenant-a", 1);

        assertEquals(JobStatus.ACTIVE, response.getStatus());
        assertEquals("tenant-a", response.getTenantId());
        assertEquals(1, response.getCreatedByUserId());
        assertEquals(5, response.getHiringManagerUserId());
        assertEquals(2, response.getNumberOfPositions());

        verify(jobVersionRepository).save(argThat(v -> v.getVersionNumber() == 1));
        JobStatusHistory created = onlyHistoryRow();
        assertEquals(JobStatusAction.CREATED, created.getAction());
        assertNull(created.getPreviousStatus());
        assertEquals("ACTIVE", created.getNewStatus());
        assertNull(created.getReason());
        assertEquals(1, created.getChangedByUserId());
        assertEquals("tenant-a", created.getTenantId());
    }

    @Test
    void createJob_shouldMapClientFromRequestToEntityAndResponse() {

        CreateJobRequest request = new CreateJobRequest();
        request.setTitle("Backend Engineer");
        request.setDescription("Build backend services");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.REMOTE);
        request.setNumberOfPositions(2);
        request.setHiringManagerUserId(5);
        request.setClient("Acme Corp");

        when(jobRepository.save(any(Job.class))).thenAnswer(invocation -> invocation.getArgument(0));

        JobResponse response = jobService.createJob(request, "tenant-a", 1);

        assertEquals("Acme Corp", response.getClient());
        verify(jobVersionRepository).save(argThat(v -> "Acme Corp".equals(v.getClient())));
    }

    // ---------- JD document: create ----------

    @Test
    void createJob_withInlineJdDocument_uploadsUsingTheRealPersistedJobIdAsOwnerId() {

        UUID jobId = UUID.randomUUID();
        when(jobRepository.save(any(Job.class))).thenAnswer(invocation -> {
            Job job = invocation.getArgument(0);
            if (job.getId() == null) {
                job.setId(jobId);
            }
            return job;
        });
        when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("Bearer t"));

        UUID documentId = UUID.randomUUID();
        when(documentServiceClient.uploadDocument(eq(jobId.toString()), any(), any(), any(), eq("Bearer t")))
                .thenReturn(new com.handigital.talenthiring.jobservice.client.DocumentClientResponse(
                        documentId, "jd.pdf", "application/pdf", 5L, "checksum"));

        CreateJobRequest request = new CreateJobRequest();
        request.setTitle("Backend Engineer");
        request.setDescription("Build backend services");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.REMOTE);
        request.setNumberOfPositions(2);
        request.setHiringManagerUserId(5);
        request.setJdDocument(java.util.Base64.getEncoder().encodeToString(
                new byte[]{'%', 'P', 'D', 'F', '-'}));

        JobResponse response = jobService.createJob(request, "tenant-a", 1);

        assertEquals(documentId, response.getJdDocumentId());
        verify(documentServiceClient).uploadDocument(eq(jobId.toString()), any(), eq("application/pdf"), any(), eq("Bearer t"));
    }

    @Test
    void createJob_jdDocumentNotValidBase64_throwsIllegalArgumentException_andNeverCallsDocumentService() {

        CreateJobRequest request = new CreateJobRequest();
        request.setTitle("Backend Engineer");
        request.setDescription("Build backend services");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.REMOTE);
        request.setNumberOfPositions(2);
        request.setHiringManagerUserId(5);
        request.setJdDocument("not valid base64 !!!");

        assertThrows(IllegalArgumentException.class, () -> jobService.createJob(request, "tenant-a", 1));

        verify(jobRepository, never()).save(any());
        verifyNoInteractions(documentServiceClient);
    }

    @Test
    void createJob_withPreUploadedJdDocumentId_rejectsWhenItDoesNotBelongToTenant() {

        UUID foreignDocumentId = UUID.randomUUID();
        when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("Bearer t"));
        when(documentServiceClient.validateDocumentBelongsToTenant(foreignDocumentId, "Bearer t"))
                .thenReturn(false);

        CreateJobRequest request = new CreateJobRequest();
        request.setTitle("Backend Engineer");
        request.setDescription("Build backend services");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.REMOTE);
        request.setNumberOfPositions(2);
        request.setHiringManagerUserId(5);
        request.setJdDocumentId(foreignDocumentId);

        assertThrows(IllegalArgumentException.class, () -> jobService.createJob(request, "tenant-a", 1));

        verify(jobRepository, never()).save(any());
    }

    // ---------- get / tenant isolation ----------

    @Test
    void getJob_shouldThrowWhenNotFoundInTenant() {

        UUID jobId = UUID.randomUUID();

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.empty());

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.empty());

        assertThrows(JobNotFoundException.class, () -> jobService.getJob(jobId, "tenant-a"));
    }

    // ---------- update ----------

    @Test
    void updateJob_shouldApplyChangesAndCreateNewVersion() {

        UUID jobId = UUID.randomUUID();
        Job job = sampleJob(jobId, "tenant-a", JobStatus.ACTIVE);

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobVersionRepository.countByTenantIdAndJobId("tenant-a", jobId)).thenReturn(1);

        UpdateJobRequest request = updateRequest();
        request.setTitle("Senior Backend Engineer");
        request.setChangeReason("Bumped seniority");

        JobResponse response = jobService.updateJob(jobId, "tenant-a", request, 2);

        assertEquals("Senior Backend Engineer", response.getTitle());
        assertEquals(2, response.getUpdatedByUserId());
        verify(jobVersionRepository).save(argThat(v -> v.getVersionNumber() == 2 && "Bumped seniority".equals(v.getChangeReason())));
    }

    @Test
    void updateJob_withClient_shouldOverwriteExistingClient() {

        UUID jobId = UUID.randomUUID();
        Job job = sampleJob(jobId, "tenant-a", JobStatus.ACTIVE);
        job.setClient("Old Client");

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobVersionRepository.countByTenantIdAndJobId("tenant-a", jobId)).thenReturn(1);

        UpdateJobRequest request = updateRequest();
        request.setClient("New Client");

        JobResponse response = jobService.updateJob(jobId, "tenant-a", request, 2);

        assertEquals("New Client", response.getClient());
        verify(jobVersionRepository).save(argThat(v -> v.getVersionNumber() == 2 && "New Client".equals(v.getClient())));
    }

    @Test
    void updateJob_omittingClient_shouldPreserveExistingClient() {

        UUID jobId = UUID.randomUUID();
        Job job = sampleJob(jobId, "tenant-a", JobStatus.ACTIVE);
        job.setClient("Persisted Client");

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobVersionRepository.countByTenantIdAndJobId("tenant-a", jobId)).thenReturn(1);

        // updateRequest() never calls setClient(), so it stays null here.
        JobResponse response = jobService.updateJob(jobId, "tenant-a", updateRequest(), 2);

        assertEquals("Persisted Client", response.getClient());
    }

    // ---------- JD document: update ----------

    @Test
    void updateJob_withInlineJdDocument_uploadsNewDocumentThenDeletesThePreviousOneOnlyAfterSuccess() {

        UUID jobId = UUID.randomUUID();
        UUID oldDocumentId = UUID.randomUUID();
        UUID newDocumentId = UUID.randomUUID();

        Job job = sampleJob(jobId, "tenant-a", JobStatus.ACTIVE);
        job.setJdDocumentId(oldDocumentId);

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobVersionRepository.countByTenantIdAndJobId("tenant-a", jobId)).thenReturn(1);
        when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("Bearer t"));
        when(documentServiceClient.uploadDocument(eq(jobId.toString()), any(), any(), any(), eq("Bearer t")))
                .thenReturn(new com.handigital.talenthiring.jobservice.client.DocumentClientResponse(
                        newDocumentId, "jd.pdf", "application/pdf", 5L, "checksum"));

        UpdateJobRequest request = updateRequest();
        request.setJdDocument(java.util.Base64.getEncoder().encodeToString(new byte[]{'%', 'P', 'D', 'F', '-'}));

        JobResponse response = jobService.updateJob(jobId, "tenant-a", request, 2);

        assertEquals(newDocumentId, response.getJdDocumentId());

        org.mockito.InOrder inOrder = inOrder(documentServiceClient);
        inOrder.verify(documentServiceClient).uploadDocument(eq(jobId.toString()), any(), any(), any(), eq("Bearer t"));
        inOrder.verify(documentServiceClient).deleteDocument(oldDocumentId, "Bearer t");
    }

    @Test
    void updateJob_omittingBothJdFields_clearsExistingReferenceAndBestEffortDeletesTheOldDocument() {

        UUID jobId = UUID.randomUUID();
        UUID oldDocumentId = UUID.randomUUID();

        Job job = sampleJob(jobId, "tenant-a", JobStatus.ACTIVE);
        job.setJdDocumentId(oldDocumentId);

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobVersionRepository.countByTenantIdAndJobId("tenant-a", jobId)).thenReturn(1);
        when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("Bearer t"));

        JobResponse response = jobService.updateJob(jobId, "tenant-a", updateRequest(), 2);

        assertEquals(null, response.getJdDocumentId());
        verify(documentServiceClient).deleteDocument(oldDocumentId, "Bearer t");
    }

    @Test
    void updateJob_deletingSupersededJdDocumentFails_doesNotFailTheUpdateItself() {

        UUID jobId = UUID.randomUUID();
        UUID oldDocumentId = UUID.randomUUID();
        UUID newDocumentId = UUID.randomUUID();

        Job job = sampleJob(jobId, "tenant-a", JobStatus.ACTIVE);
        job.setJdDocumentId(oldDocumentId);

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobVersionRepository.countByTenantIdAndJobId("tenant-a", jobId)).thenReturn(1);
        when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("Bearer t"));
        when(documentServiceClient.uploadDocument(any(), any(), any(), any(), any()))
                .thenReturn(new com.handigital.talenthiring.jobservice.client.DocumentClientResponse(
                        newDocumentId, "jd.pdf", "application/pdf", 5L, "checksum"));
        doThrow(new com.handigital.talenthiring.jobservice.exception.ExternalServiceException("down"))
                .when(documentServiceClient).deleteDocument(oldDocumentId, "Bearer t");

        UpdateJobRequest request = updateRequest();
        request.setJdDocument(java.util.Base64.getEncoder().encodeToString(new byte[]{'%', 'P', 'D', 'F', '-'}));

        JobResponse response = jobService.updateJob(jobId, "tenant-a", request, 2);

        assertEquals(newDocumentId, response.getJdDocumentId());
    }

    @Test
    void updateJob_shouldRejectWhenJobIsClosed() {

        UUID jobId = UUID.randomUUID();
        Job job = sampleJob(jobId, "tenant-a", JobStatus.CLOSED);

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));

        assertThrows(JobNotEditableException.class,
                () -> jobService.updateJob(jobId, "tenant-a", updateRequest(), 2));
    }

    @Test
    void updateJob_shouldRejectWhenJobIsArchived() {

        UUID jobId = UUID.randomUUID();
        Job job = sampleJob(jobId, "tenant-a", JobStatus.ARCHIVED);

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));

        assertThrows(JobNotEditableException.class,
                () -> jobService.updateJob(jobId, "tenant-a", updateRequest(), 2));
    }

    // ---------- internal lifecycle: ACTIVE / HOLD / CLOSED ----------

    private Job stubJob(JobStatus status) {
        UUID jobId = UUID.randomUUID();
        Job job = sampleJob(jobId, "tenant-a", status);
        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));
        return job;
    }

    private static UpdateJobStatusRequest statusRequest(JobStatus status, String reason) {
        UpdateJobStatusRequest request = new UpdateJobStatusRequest();
        request.setStatus(status);
        request.setReason(reason);
        return request;
    }

    private JobStatusHistory onlyHistoryRow() {
        ArgumentCaptor<JobStatusHistory> captor = ArgumentCaptor.forClass(JobStatusHistory.class);
        verify(jobStatusHistoryRepository).save(captor.capture());
        return captor.getValue();
    }

    @ParameterizedTest(name = "{0} -> {1} via PATCH is allowed ({2})")
    @CsvSource({
            "ACTIVE, HOLD, HOLD",
            "ACTIVE, CLOSED, CLOSE",
            "HOLD, ACTIVE, RESUME",
            "HOLD, CLOSED, CLOSE"
    })
    void updateStatus_allowedTransition_changesStatusAndRecordsOneHistoryRow(
            JobStatus from, JobStatus to, JobStatusAction expectedAction) {

        Job job = stubJob(from);

        JobResponse response = jobService.updateStatus(job.getId(), "tenant-a", statusRequest(to, "  budget freeze  "), 2);

        assertEquals(to, response.getStatus());
        assertEquals(2, response.getUpdatedByUserId());
        JobStatusHistory row = onlyHistoryRow();
        assertEquals(expectedAction, row.getAction());
        assertEquals(from.name(), row.getPreviousStatus());
        assertEquals(to.name(), row.getNewStatus());
        assertEquals("budget freeze", row.getReason());
        assertEquals(2, row.getChangedByUserId());
        assertEquals(job.getId(), row.getJobId());
        assertEquals("tenant-a", row.getTenantId());
    }

    @ParameterizedTest(name = "{0} -> {1} via PATCH is rejected")
    @CsvSource({
            "CLOSED, ACTIVE",
            "CLOSED, HOLD",
            "ACTIVE, ARCHIVED",
            "HOLD, ARCHIVED",
            "CLOSED, ARCHIVED",
            "ARCHIVED, ACTIVE",
            "ARCHIVED, HOLD",
            "ARCHIVED, CLOSED"
    })
    void updateStatus_disallowedTransition_isRejectedWithoutChangingAnything(JobStatus from, JobStatus to) {

        Job job = stubJob(from);

        assertThrows(InvalidJobStatusTransitionException.class,
                () -> jobService.updateStatus(job.getId(), "tenant-a", statusRequest(to, null), 2));

        assertEquals(from, job.getStatus());
        verify(jobStatusHistoryRepository, never()).save(any());
    }

    @ParameterizedTest(name = "{0} -> {0} is a successful no-op")
    @EnumSource(JobStatus.class)
    void updateStatus_toCurrentStatus_succeedsWithoutHistory(JobStatus status) {

        Job job = stubJob(status);

        JobResponse response = jobService.updateStatus(job.getId(), "tenant-a", statusRequest(status, "again"), 2);

        assertEquals(status, response.getStatus());
        assertNull(response.getUpdatedByUserId());
        verify(jobStatusHistoryRepository, never()).save(any());
    }

    @Test
    void updateStatus_closedToActive_pointsTheCallerAtReopen() {

        Job job = stubJob(JobStatus.CLOSED);

        InvalidJobStatusTransitionException ex = assertThrows(InvalidJobStatusTransitionException.class,
                () -> jobService.updateStatus(job.getId(), "tenant-a", statusRequest(JobStatus.ACTIVE, null), 2));
        assertTrue(ex.getMessage().contains("reopen"));
    }

    @Test
    void updateStatus_blankReason_isStoredAsNull() {

        Job job = stubJob(JobStatus.ACTIVE);

        jobService.updateStatus(job.getId(), "tenant-a", statusRequest(JobStatus.HOLD, "   "), 2);

        assertNull(onlyHistoryRow().getReason());
    }

    @Test
    void updateStatus_close_setsClosedAt_andKeepsActivatedAt() {

        Job job = stubJob(JobStatus.ACTIVE);
        OffsetDateTime activatedAt = OffsetDateTime.now().minusDays(3);
        job.setActivatedAt(activatedAt);

        JobResponse response = jobService.updateStatus(job.getId(), "tenant-a", statusRequest(JobStatus.CLOSED, null), 2);

        assertEquals(JobStatus.CLOSED, response.getStatus());
        assertNotNull(response.getClosedAt());
        assertEquals(activatedAt, response.getActivatedAt());
    }

    @Test
    void updateStatus_holdAndResume_doNotTouchClosedAt() {

        Job job = stubJob(JobStatus.ACTIVE);

        jobService.updateStatus(job.getId(), "tenant-a", statusRequest(JobStatus.HOLD, null), 2);
        assertNull(job.getClosedAt());
        JobResponse resumed = jobService.updateStatus(job.getId(), "tenant-a", statusRequest(JobStatus.ACTIVE, null), 2);

        assertEquals(JobStatus.ACTIVE, resumed.getStatus());
        assertNull(resumed.getClosedAt());
        verify(jobStatusHistoryRepository, times(2)).save(any());
    }

    // ---------- reopen ----------

    @Test
    void reopen_closedJob_becomesActive_clearsClosedAt_andRecordsReopen() {

        Job job = stubJob(JobStatus.CLOSED);
        job.setClosedAt(OffsetDateTime.now().minusDays(1));

        JobResponse response = jobService.reopen(job.getId(), "tenant-a", "new budget approved", 4);

        assertEquals(JobStatus.ACTIVE, response.getStatus());
        assertNull(response.getClosedAt());
        assertNotNull(response.getActivatedAt());
        JobStatusHistory row = onlyHistoryRow();
        assertEquals(JobStatusAction.REOPEN, row.getAction());
        assertEquals("CLOSED", row.getPreviousStatus());
        assertEquals("ACTIVE", row.getNewStatus());
        assertEquals("new budget approved", row.getReason());
        assertEquals(4, row.getChangedByUserId());
    }

    @Test
    void reopen_activeJob_isASuccessfulNoOp() {

        Job job = stubJob(JobStatus.ACTIVE);

        assertEquals(JobStatus.ACTIVE, jobService.reopen(job.getId(), "tenant-a", null, 4).getStatus());
        verify(jobStatusHistoryRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = JobStatus.class, names = {"HOLD", "ARCHIVED"})
    void reopen_isOnlyForClosedJobs(JobStatus status) {

        Job job = stubJob(status);

        assertThrows(InvalidJobStatusTransitionException.class,
                () -> jobService.reopen(job.getId(), "tenant-a", null, 4));
        assertEquals(status, job.getStatus());
        verify(jobStatusHistoryRepository, never()).save(any());
    }

    @Test
    void reopen_jobInAnotherTenant_isNotFound() {

        UUID jobId = UUID.randomUUID();
        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.empty());
        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.empty());

        assertThrows(JobNotFoundException.class, () -> jobService.reopen(jobId, "tenant-a", null, 4));
    }

    // ---------- legacy approval history (read-only) ----------

    @Test
    void listApprovalHistory_returnsLegacyRowsWithTheirOriginalStatuses() {

        Job job = stubJob(JobStatus.ACTIVE);
        JobApprovalHistory legacy = new JobApprovalHistory(
                "tenant-a", job.getId(), ApprovalAction.APPROVED, "PENDING_APPROVAL", "APPROVED", "ok", 9);
        when(jobApprovalHistoryRepository.findByTenantIdAndJobIdOrderByActedAtDesc(
                eq("tenant-a"), eq(job.getId()), any()))
                .thenReturn(new PageImpl<>(List.of(legacy)));

        JobApprovalHistoryResponse response = jobService
                .listApprovalHistory(job.getId(), "tenant-a", Pageable.unpaged())
                .getContent().get(0);

        assertEquals(ApprovalAction.APPROVED, response.getAction());
        assertEquals("PENDING_APPROVAL", response.getPreviousStatus());
        assertEquals("APPROVED", response.getNewStatus());
        verify(jobApprovalHistoryRepository, never()).save(any());
    }

    // ---------- recruiters ----------

    @Test
    void assignRecruiter_shouldSaveAssignment() {

        UUID jobId = UUID.randomUUID();
        Job job = sampleJob(jobId, "tenant-a", JobStatus.ACTIVE);

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobRecruiterRepository.existsByTenantIdAndJobIdAndRecruiterUserId("tenant-a", jobId, 7))
                .thenReturn(false);
        when(jobRecruiterRepository.save(any(JobRecruiter.class))).thenAnswer(invocation -> invocation.getArgument(0));

        AssignRecruiterRequest request = new AssignRecruiterRequest();
        request.setRecruiterUserId(7);

        JobRecruiterResponse response = jobService.assignRecruiter(jobId, "tenant-a", request, 3);

        assertEquals(7, response.getRecruiterUserId());
        assertEquals(3, response.getAssignedByUserId());
    }

    @Test
    void assignRecruiter_shouldRejectDuplicateAssignment() {

        UUID jobId = UUID.randomUUID();
        Job job = sampleJob(jobId, "tenant-a", JobStatus.ACTIVE);

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobRecruiterRepository.existsByTenantIdAndJobIdAndRecruiterUserId("tenant-a", jobId, 7))
                .thenReturn(true);

        AssignRecruiterRequest request = new AssignRecruiterRequest();
        request.setRecruiterUserId(7);

        assertThrows(DuplicateRecruiterAssignmentException.class,
                () -> jobService.assignRecruiter(jobId, "tenant-a", request, 3));

        verify(jobRecruiterRepository, never()).save(any());
    }

    @Test
    void removeRecruiter_shouldDeleteExistingAssignment() {

        UUID jobId = UUID.randomUUID();
        Job job = sampleJob(jobId, "tenant-a", JobStatus.ACTIVE);
        JobRecruiter recruiter = new JobRecruiter("tenant-a", jobId, 7, 3);

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobRecruiterRepository.findByTenantIdAndJobIdAndRecruiterUserId("tenant-a", jobId, 7))
                .thenReturn(Optional.of(recruiter));

        jobService.removeRecruiter(jobId, "tenant-a", 7);

        verify(jobRecruiterRepository).delete(recruiter);
    }

    @Test
    void removeRecruiter_shouldThrowWhenNotAssigned() {

        UUID jobId = UUID.randomUUID();
        Job job = sampleJob(jobId, "tenant-a", JobStatus.ACTIVE);

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobRecruiterRepository.findByTenantIdAndJobIdAndRecruiterUserId("tenant-a", jobId, 7))
                .thenReturn(Optional.empty());

        assertThrows(JobRecruiterNotFoundException.class,
                () -> jobService.removeRecruiter(jobId, "tenant-a", 7));
    }

    // ---------- archive ----------

    @Test
    void archive_shouldSetStatusToArchived() {

        UUID jobId = UUID.randomUUID();
        Job job = sampleJob(jobId, "tenant-a", JobStatus.ACTIVE);

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));

        JobResponse response = jobService.archive(jobId, "tenant-a", 1);

        assertEquals(JobStatus.ARCHIVED, response.getStatus());
        JobStatusHistory row = onlyHistoryRow();
        assertEquals(JobStatusAction.ARCHIVE, row.getAction());
        assertEquals("ACTIVE", row.getPreviousStatus());
        assertEquals("ARCHIVED", row.getNewStatus());
    }

    @Test
    void archive_shouldBeIdempotentWhenAlreadyArchived() {

        UUID jobId = UUID.randomUUID();
        Job job = sampleJob(jobId, "tenant-a", JobStatus.ARCHIVED);

        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));

        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));

        JobResponse response = jobService.archive(jobId, "tenant-a", 1);

        assertEquals(JobStatus.ARCHIVED, response.getStatus());
        assertNull(response.getUpdatedByUserId());
        verify(jobStatusHistoryRepository, never()).save(any());
    }

    @Test
    void createJob_withRecruiterUserIds_persistsRecruiterAssignments() {
        CreateJobRequest request = new CreateJobRequest();
        request.setTitle("Backend Engineer");
        request.setDescription("Build backend services");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.REMOTE);
        request.setNumberOfPositions(2);
        request.setRecruiterUserIds(List.of(10, 20));

        when(jobRepository.save(any(Job.class))).thenAnswer(invocation -> invocation.getArgument(0));

        JobResponse response = jobService.createJob(request, "tenant-a", 1);

        verify(jobRecruiterRepository, times(2)).save(any(JobRecruiter.class));
    }

    @Test
    void updateJob_withRecruiterUserIds_synchronizesRecruiterAssignments() {
        UUID jobId = UUID.randomUUID();
        Job job = sampleJob(jobId, "tenant-a", JobStatus.ACTIVE);
        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobVersionRepository.countByTenantIdAndJobId("tenant-a", jobId)).thenReturn(1);

        UpdateJobRequest request = updateRequest();
        request.setRecruiterUserIds(List.of(30, 40));

        jobService.updateJob(jobId, "tenant-a", request, 1);

        verify(jobRecruiterRepository).deleteByTenantIdAndJobId("tenant-a", jobId);
        verify(jobRecruiterRepository, times(2)).save(any(JobRecruiter.class));
    }

    @Test
    void updateJob_withNullHiringManagerUserId_clearsHiringManager() {
        UUID jobId = UUID.randomUUID();
        Job job = sampleJob(jobId, "tenant-a", JobStatus.ACTIVE);
        job.setHiringManagerUserId(5);
        when(jobRepository.findByIdAndTenantId(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobRepository.findByIdAndTenantIdForUpdate(jobId, "tenant-a")).thenReturn(Optional.of(job));
        when(jobVersionRepository.countByTenantIdAndJobId("tenant-a", jobId)).thenReturn(1);

        UpdateJobRequest request = updateRequest();
        request.setHiringManagerUserId(null);

        JobResponse response = jobService.updateJob(jobId, "tenant-a", request, 1);

        assertNull(job.getHiringManagerUserId());
        assertNull(response.getHiringManagerUserId());
    }


    // ---------- helpers ----------

    private Job sampleJob(UUID id, String tenantId, JobStatus status) {

        Job job = new Job(
                tenantId,
                "Title",
                "Description",
                EmploymentType.FULL_TIME,
                WorkMode.REMOTE,
                2,
                5,
                1
        );

        job.setId(id);
        job.setStatus(status);

        return job;
    }

    private UpdateJobRequest updateRequest() {

        UpdateJobRequest request = new UpdateJobRequest();
        request.setTitle("Title");
        request.setDescription("Description");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.REMOTE);
        request.setNumberOfPositions(2);
        request.setHiringManagerUserId(5);

        return request;
    }
}
