package com.handigital.talenthiring.jobservice.controller;

import com.handigital.talenthiring.jobservice.client.audit.AuditClient;
import com.handigital.talenthiring.jobservice.client.audit.AuditEventPayload;
import com.handigital.talenthiring.jobservice.dto.ApiResponse;
import com.handigital.talenthiring.jobservice.dto.CreateJobRequest;
import com.handigital.talenthiring.jobservice.dto.JobDistributionRequest;
import com.handigital.talenthiring.jobservice.dto.JobDistributionResponse;
import com.handigital.talenthiring.jobservice.dto.JobResponse;
import com.handigital.talenthiring.jobservice.dto.UpdateJobRequest;
import com.handigital.talenthiring.jobservice.dto.UpdateJobStatusRequest;
import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.JobStatus;
import com.handigital.talenthiring.jobservice.entity.WorkMode;
import com.handigital.talenthiring.jobservice.security.AuthenticatedUser;
import com.handigital.talenthiring.jobservice.service.JobService;
import com.handigital.talenthiring.jobservice.dto.AssignRecruiterRequest;
import com.handigital.talenthiring.jobservice.exception.DuplicateRecruiterAssignmentException;
import com.handigital.talenthiring.jobservice.exception.InvalidJobStatusTransitionException;
import com.handigital.talenthiring.jobservice.exception.JobNotEditableException;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JobAuditControllerTest {

    @Mock
    private JobService jobService;

    @Mock
    private AuditClient auditClient;

    private JobController controller;

    private final AuthenticatedUser principal = new AuthenticatedUser(
            10, "recruiter@example.com", "STAFF", "tenant-job-test", Set.of("job.manage")
    );

    @BeforeEach
    void setUp() {
        controller = new JobController(jobService, auditClient);
    }

    @Test
    void createJob_emitsJobCreatedAuditEvent() {
        UUID jobId = UUID.randomUUID();
        CreateJobRequest request = new CreateJobRequest();
        request.setTitle("Senior Engineer");
        request.setDepartment("Engineering");
        request.setLocation("Remote");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.REMOTE);

        JobResponse mockResponse = new JobResponse();
        mockResponse.setId(jobId);
        mockResponse.setTitle("Senior Engineer");
        mockResponse.setStatus(JobStatus.ACTIVE);

        when(jobService.createJob(any(), eq("tenant-job-test"), eq(10))).thenReturn(mockResponse);

        ResponseEntity<JobResponse> response = controller.createJob(principal, request);

        assertEquals(201, response.getStatusCode().value());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("JOB_CREATED", payload.action());
        assertEquals("JOB", payload.module());
        assertEquals("job", payload.entityType());
        assertEquals(jobId.toString(), payload.entityId());
        assertEquals("tenant-job-test", payload.tenantId());
        assertEquals(10, payload.actorId());
        assertEquals("recruiter@example.com", payload.actorName());
        assertEquals("Senior Engineer", payload.newValue());
    }

    @Test
    void updateJob_emitsJobUpdatedAuditEvent() {
        UUID jobId = UUID.randomUUID();
        UpdateJobRequest request = new UpdateJobRequest();
        request.setTitle("Lead Architect");
        request.setDepartment("Architecture");
        request.setLocation("Remote");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.REMOTE);

        JobResponse mockResponse = new JobResponse();
        mockResponse.setId(jobId);
        mockResponse.setTitle("Lead Architect");
        mockResponse.setStatus(JobStatus.ACTIVE);

        when(jobService.updateJob(eq(jobId), eq("tenant-job-test"), any(), eq(10))).thenReturn(mockResponse);

        ResponseEntity<JobResponse> response = controller.updateJob(principal, jobId, request);

        assertEquals(200, response.getStatusCode().value());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("JOB_UPDATED", payload.action());
        assertEquals(jobId.toString(), payload.entityId());
        assertEquals("Lead Architect", payload.newValue());
    }

    @Test
    void updateStatus_hold_emitsJobStatusChangedAuditEvent() {
        UUID jobId = UUID.randomUUID();
        UpdateJobStatusRequest request = new UpdateJobStatusRequest();
        request.setStatus(JobStatus.HOLD);
        request.setReason("Hiring budget review");

        JobResponse mockResponse = new JobResponse();
        mockResponse.setId(jobId);
        mockResponse.setTitle("Senior Engineer");
        mockResponse.setStatus(JobStatus.HOLD);

        when(jobService.updateStatus(eq(jobId), eq("tenant-job-test"), any(), eq(10))).thenReturn(mockResponse);

        ResponseEntity<JobResponse> response = controller.updateStatus(principal, jobId, request);

        assertEquals(200, response.getStatusCode().value());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("JOB_STATUS_CHANGED", payload.action());
        assertEquals(jobId.toString(), payload.entityId());
        assertEquals("HOLD", payload.newValue());
        assertEquals("Hiring budget review", payload.reason());
    }

    @Test
    void updateStatus_closed_emitsJobClosedAuditEvent() {
        UUID jobId = UUID.randomUUID();
        UpdateJobStatusRequest request = new UpdateJobStatusRequest();
        request.setStatus(JobStatus.CLOSED);
        request.setReason("Position filled");

        JobResponse mockResponse = new JobResponse();
        mockResponse.setId(jobId);
        mockResponse.setTitle("Senior Engineer");
        mockResponse.setStatus(JobStatus.CLOSED);

        when(jobService.updateStatus(eq(jobId), eq("tenant-job-test"), any(), eq(10))).thenReturn(mockResponse);

        ResponseEntity<JobResponse> response = controller.updateStatus(principal, jobId, request);

        assertEquals(200, response.getStatusCode().value());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("JOB_CLOSED", payload.action());
        assertEquals(jobId.toString(), payload.entityId());
        assertEquals("CLOSED", payload.newValue());
        assertEquals("Position filled", payload.reason());
    }

    @Test
    void publishDistributions_emitsJobPublishedAuditEvent() {
        UUID jobId = UUID.randomUUID();
        JobDistributionRequest request = new JobDistributionRequest(List.of("HAN_CAREERS", "LINKEDIN"));

        JobDistributionResponse r1 = new JobDistributionResponse("HAN_CAREERS", "PUBLISHED", null, Instant.now());
        JobDistributionResponse r2 = new JobDistributionResponse("LINKEDIN", "PUBLISHED", null, Instant.now());
        when(jobService.publishDistributions(eq(jobId), eq("tenant-job-test"), any())).thenReturn(List.of(r1, r2));

        ResponseEntity<ApiResponse<List<JobDistributionResponse>>> response =
                controller.publishDistributions(principal, jobId, request);

        assertEquals(200, response.getStatusCode().value());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("JOB_PUBLISHED", payload.action());
        assertEquals(jobId.toString(), payload.entityId());
        assertEquals("HAN_CAREERS, LINKEDIN", payload.newValue());
    }

    @Test
    void archive_emitsJobArchivedAuditEvent() {
        UUID jobId = UUID.randomUUID();
        JobResponse mockResponse = new JobResponse();
        mockResponse.setId(jobId);
        mockResponse.setStatus(JobStatus.ARCHIVED);

        when(jobService.archive(eq(jobId), eq("tenant-job-test"), eq(10))).thenReturn(mockResponse);

        ResponseEntity<JobResponse> response = controller.archive(principal, jobId);

        assertEquals(200, response.getStatusCode().value());
        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emit(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("JOB_ARCHIVED", payload.action());
        assertEquals(jobId.toString(), payload.entityId());
    }

    @Test
    void updateStatus_invalidTransition_emitsFailedAuditEventAndRethrows() {
        UUID jobId = UUID.randomUUID();
        UpdateJobStatusRequest request = new UpdateJobStatusRequest();
        request.setStatus(JobStatus.ACTIVE);
        request.setReason("Reopen via patch");

        when(jobService.updateStatus(eq(jobId), eq("tenant-job-test"), any(), eq(10)))
                .thenThrow(new InvalidJobStatusTransitionException("A closed job can only be made ACTIVE again with the explicit reopen action."));

        assertThrows(InvalidJobStatusTransitionException.class, () -> controller.updateStatus(principal, jobId, request));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("JOB_STATUS_CHANGE_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals("job", payload.entityType());
        assertEquals(jobId.toString(), payload.entityId());
        assertEquals("tenant-job-test", payload.tenantId());
        assertEquals(10, payload.actorId());
        assertEquals("recruiter@example.com", payload.actorName());
    }

    @Test
    void updateJob_whenNotEditable_emitsFailedAuditEventAndRethrows() {
        UUID jobId = UUID.randomUUID();
        UpdateJobRequest request = new UpdateJobRequest();
        request.setTitle("Updated Title");

        when(jobService.updateJob(eq(jobId), eq("tenant-job-test"), any(), eq(10)))
                .thenThrow(new JobNotEditableException(jobId, JobStatus.CLOSED));

        assertThrows(JobNotEditableException.class, () -> controller.updateJob(principal, jobId, request));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("JOB_UPDATE_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals(jobId.toString(), payload.entityId());
        assertEquals("tenant-job-test", payload.tenantId());
    }

    @Test
    void reopen_invalidTransition_emitsFailedAuditEventAndRethrows() {
        UUID jobId = UUID.randomUUID();

        when(jobService.reopen(eq(jobId), eq("tenant-job-test"), any(), eq(10)))
                .thenThrow(new InvalidJobStatusTransitionException("Only a CLOSED job can be reopened; this job is ACTIVE."));

        assertThrows(InvalidJobStatusTransitionException.class, () -> controller.reopen(principal, jobId, null));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("JOB_REOPEN_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals(jobId.toString(), payload.entityId());
    }

    @Test
    void assignRecruiter_duplicate_emitsFailedAuditEventAndRethrows() {
        UUID jobId = UUID.randomUUID();
        AssignRecruiterRequest request = new AssignRecruiterRequest();
        request.setRecruiterUserId(25);

        when(jobService.assignRecruiter(eq(jobId), eq("tenant-job-test"), any(), eq(10)))
                .thenThrow(new DuplicateRecruiterAssignmentException(jobId, 25));

        assertThrows(DuplicateRecruiterAssignmentException.class, () -> controller.assignRecruiter(principal, jobId, request));

        ArgumentCaptor<AuditEventPayload> captor = ArgumentCaptor.forClass(AuditEventPayload.class);
        verify(auditClient).emitFailure(captor.capture());

        AuditEventPayload payload = captor.getValue();
        assertEquals("JOB_RECRUITER_ASSIGNMENT_FAILED", payload.action());
        assertEquals("FAILED", payload.outcome());
        assertEquals(jobId.toString(), payload.entityId());
    }
}
