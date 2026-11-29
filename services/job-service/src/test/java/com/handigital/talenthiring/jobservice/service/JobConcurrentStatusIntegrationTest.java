package com.handigital.talenthiring.jobservice.service;

import com.handigital.talenthiring.jobservice.client.DocumentClientResponse;
import com.handigital.talenthiring.jobservice.client.DocumentServiceClient;
import com.handigital.talenthiring.jobservice.dto.CreateJobRequest;
import com.handigital.talenthiring.jobservice.dto.JobResponse;
import com.handigital.talenthiring.jobservice.dto.UpdateJobRequest;
import com.handigital.talenthiring.jobservice.dto.UpdateJobStatusRequest;
import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.Job;
import com.handigital.talenthiring.jobservice.entity.JobStatus;
import com.handigital.talenthiring.jobservice.entity.JobStatusAction;
import com.handigital.talenthiring.jobservice.entity.JobStatusHistory;
import com.handigital.talenthiring.jobservice.entity.WorkMode;
import com.handigital.talenthiring.jobservice.exception.JobNotEditableException;
import com.handigital.talenthiring.jobservice.repository.JobApprovalHistoryRepository;
import com.handigital.talenthiring.jobservice.repository.JobDistributionRepository;
import com.handigital.talenthiring.jobservice.repository.JobRecruiterRepository;
import com.handigital.talenthiring.jobservice.repository.JobRepository;
import com.handigital.talenthiring.jobservice.repository.JobStatusHistoryRepository;
import com.handigital.talenthiring.jobservice.repository.JobVersionRepository;
import com.handigital.talenthiring.jobservice.security.CurrentRequestTokenResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * An edit and a status change on the same job, in two real transactions on
 * the real (Testcontainers) database. Both read the job with a row lock, so
 * they run one after the other and a stale copy can never write back an old
 * status. Every wait is bounded; a missing lock makes the assertions fail
 * rather than the test hang.
 */
@SpringBootTest
@Timeout(value = 90, unit = TimeUnit.SECONDS)
class JobConcurrentStatusIntegrationTest {

    private static final String TENANT = "tenant-concurrency";
    private static final long WAIT_SECONDS = 20;
    /** Long enough for an unblocked status change to commit many times over. */
    private static final long BLOCKED_PROBE_MILLIS = 1500;

    private static final String JD_BASE64 = Base64.getEncoder()
            .encodeToString("%PDF-1.4 job description".getBytes(StandardCharsets.US_ASCII));

    @Autowired
    private JobService jobService;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private JobStatusHistoryRepository jobStatusHistoryRepository;

    @Autowired
    private JobVersionRepository jobVersionRepository;

    @Autowired
    private JobRecruiterRepository jobRecruiterRepository;

    @Autowired
    private JobApprovalHistoryRepository jobApprovalHistoryRepository;

    @Autowired
    private JobDistributionRepository jobDistributionRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    // The edit is paused inside its transaction at the JD upload.
    @MockitoBean
    private DocumentServiceClient documentServiceClient;

    @MockitoBean
    private CurrentRequestTokenResolver tokenResolver;

    @BeforeEach
    void cleanTenant() {
        jobStatusHistoryRepository.deleteAll();
        jobApprovalHistoryRepository.deleteAll();
        jobDistributionRepository.deleteAll();
        jobRecruiterRepository.deleteAll();
        jobVersionRepository.deleteAll();
        jobRepository.deleteAll();
        when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("test-bearer"));
    }

    @Test
    void aCloseArrivingWhileAnEditIsInFlight_waitsForTheEdit_andTheJobEndsClosed() throws Exception {
        UUID jobId = jobService.createJob(createRequest(), TENANT, 1).getId();

        CountDownLatch editHoldsTheJob = new CountDownLatch(1);
        CountDownLatch releaseEdit = new CountDownLatch(1);
        when(documentServiceClient.uploadDocument(any(), any(), any(), any(), any())).thenAnswer(invocation -> {
            editHoldsTheJob.countDown();
            if (!releaseEdit.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("The edit was never released.");
            }
            return new DocumentClientResponse(UUID.randomUUID(), "jd.pdf", "application/pdf", 24L, null);
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // 1. The edit loads the ACTIVE job (locking it) and pauses before saving.
            Future<JobResponse> edit = pool.submit(
                    () -> jobService.updateJob(jobId, TENANT, editRequest("Edited title", JD_BASE64), 2));
            assertTrue(editHoldsTheJob.await(WAIT_SECONDS, TimeUnit.SECONDS), "the edit never reached its pause");

            // 2. A concurrent close. It must wait for the edit's row lock, not
            //    commit underneath it (which is what let the edit undo it).
            Future<JobResponse> close = pool.submit(
                    () -> jobService.updateStatus(jobId, TENANT, statusRequest(JobStatus.CLOSED, "Filled"), 3));
            assertThrows(TimeoutException.class, () -> close.get(BLOCKED_PROBE_MILLIS, TimeUnit.MILLISECONDS),
                    "the close finished while the edit still held the job");

            // 3. Let the edit commit; the close then runs on the edited row.
            releaseEdit.countDown();
            assertEquals(JobStatus.ACTIVE, edit.get(WAIT_SECONDS, TimeUnit.SECONDS).getStatus());
            assertEquals(JobStatus.CLOSED, close.get(WAIT_SECONDS, TimeUnit.SECONDS).getStatus());
        } finally {
            releaseEdit.countDown();
            pool.shutdownNow();
        }

        // 4. The persisted row is CLOSED, keeps the edit, and agrees with its history.
        Job persisted = jobRepository.findByIdAndTenantId(jobId, TENANT).orElseThrow();
        assertEquals(JobStatus.CLOSED, persisted.getStatus());
        assertNotNull(persisted.getClosedAt());
        assertEquals("Edited title", persisted.getTitle());
        assertHistory(jobId, persisted, List.of(JobStatusAction.CREATED, JobStatusAction.CLOSE));
        JobStatusHistory close = lastHistoryRow(jobId);
        assertEquals("ACTIVE", close.getPreviousStatus());
        assertEquals(3, close.getChangedByUserId());
        assertEquals("Filled", close.getReason());

        // 5. No edit can bring the closed job back to ACTIVE.
        assertThrows(JobNotEditableException.class,
                () -> jobService.updateJob(jobId, TENANT, editRequest("Too late", null), 2));
        assertEquals(JobStatus.CLOSED, jobRepository.findByIdAndTenantId(jobId, TENANT).orElseThrow().getStatus());
    }

    @Test
    void anEditArrivingWhileACloseIsInFlight_waitsForTheClose_andIsThenRejected() throws Exception {
        UUID jobId = jobService.createJob(createRequest(), TENANT, 1).getId();

        CountDownLatch closeHoldsTheJob = new CountDownLatch(1);
        CountDownLatch releaseClose = new CountDownLatch(1);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // 1. The close runs (and takes the row lock) inside a transaction
            //    that stays open until released.
            Future<JobResponse> close = pool.submit(() -> transaction.execute(status -> {
                JobResponse closed = jobService.updateStatus(jobId, TENANT, statusRequest(JobStatus.CLOSED, null), 3);
                closeHoldsTheJob.countDown();
                try {
                    if (!releaseClose.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("The close was never released.");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                return closed;
            }));
            assertTrue(closeHoldsTheJob.await(WAIT_SECONDS, TimeUnit.SECONDS), "the close never reached its pause");

            // 2. An edit started now must wait rather than read the old ACTIVE row.
            Future<JobResponse> edit = pool.submit(
                    () -> jobService.updateJob(jobId, TENANT, editRequest("Edited title", null), 2));
            assertThrows(TimeoutException.class, () -> edit.get(BLOCKED_PROBE_MILLIS, TimeUnit.MILLISECONDS),
                    "the edit finished while the close still held the job");

            // 3. Once the close commits, the edit sees CLOSED and is refused.
            releaseClose.countDown();
            assertEquals(JobStatus.CLOSED, close.get(WAIT_SECONDS, TimeUnit.SECONDS).getStatus());
            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> edit.get(WAIT_SECONDS, TimeUnit.SECONDS));
            assertInstanceOf(JobNotEditableException.class, failure.getCause());
        } finally {
            releaseClose.countDown();
            pool.shutdownNow();
        }

        Job persisted = jobRepository.findByIdAndTenantId(jobId, TENANT).orElseThrow();
        assertEquals(JobStatus.CLOSED, persisted.getStatus());
        assertNotNull(persisted.getClosedAt());
        assertEquals("Backend Engineer", persisted.getTitle());
        assertHistory(jobId, persisted, List.of(JobStatusAction.CREATED, JobStatusAction.CLOSE));
    }

    // ---------- helpers ----------

    private void assertHistory(UUID jobId, Job persisted, List<JobStatusAction> expectedActions) {
        List<JobStatusHistory> history = jobStatusHistoryRepository.findByTenantIdAndJobIdOrderByIdAsc(TENANT, jobId);
        assertEquals(expectedActions, history.stream().map(JobStatusHistory::getAction).toList());
        assertEquals(persisted.getStatus().name(), history.get(history.size() - 1).getNewStatus(),
                "the latest history row must agree with the persisted status");
    }

    private JobStatusHistory lastHistoryRow(UUID jobId) {
        List<JobStatusHistory> history = jobStatusHistoryRepository.findByTenantIdAndJobIdOrderByIdAsc(TENANT, jobId);
        return history.get(history.size() - 1);
    }

    private static CreateJobRequest createRequest() {
        CreateJobRequest request = new CreateJobRequest();
        request.setTitle("Backend Engineer");
        request.setDescription("Build and maintain backend services");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.REMOTE);
        request.setNumberOfPositions(1);
        request.setHiringManagerUserId(5);
        return request;
    }

    private static UpdateJobRequest editRequest(String title, String jdBase64) {
        UpdateJobRequest request = new UpdateJobRequest();
        request.setTitle(title);
        request.setDescription("Build and maintain backend services");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.REMOTE);
        request.setNumberOfPositions(1);
        request.setHiringManagerUserId(5);
        request.setJdDocument(jdBase64);
        return request;
    }

    private static UpdateJobStatusRequest statusRequest(JobStatus status, String reason) {
        UpdateJobStatusRequest request = new UpdateJobStatusRequest();
        request.setStatus(status);
        request.setReason(reason);
        return request;
    }
}
