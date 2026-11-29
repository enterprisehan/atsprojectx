package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.client.CandidateServiceClient;
import com.handigital.talenthiring.applicationservice.client.CandidateSummary;
import com.handigital.talenthiring.applicationservice.client.DocumentClientResponse;
import com.handigital.talenthiring.applicationservice.client.DocumentServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobSummary;
import com.handigital.talenthiring.applicationservice.dto.ApplicationResponse;
import com.handigital.talenthiring.applicationservice.dto.ApplicationTimelineEntryResponse;
import com.handigital.talenthiring.applicationservice.dto.CreateApplicationRequest;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.entity.ApplicationStatusHistory;
import com.handigital.talenthiring.applicationservice.exception.ApplicationNotFoundException;
import com.handigital.talenthiring.applicationservice.exception.ApplicationPermissionDeniedException;
import com.handigital.talenthiring.applicationservice.exception.DuplicateApplicationException;
import com.handigital.talenthiring.applicationservice.exception.InvalidStatusTransitionException;
import com.handigital.talenthiring.applicationservice.mapper.ApplicationMapper;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.repository.ApplicationStatusHistoryRepository;
import com.handigital.talenthiring.applicationservice.security.AuthenticatedUser;
import com.handigital.talenthiring.applicationservice.security.CurrentRequestTokenResolver;
import com.handigital.talenthiring.applicationservice.security.PublicTokenService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ApplicationServiceTest {

    @Mock
    private ApplicationRepository applicationRepository;

    @Mock
    private DocumentServiceClient documentServiceClient;

    @Mock
    private ApplicationStatusHistoryRepository statusHistoryRepository;

    @Mock
    private CandidateServiceClient candidateServiceClient;

    @Mock
    private JobServiceClient jobServiceClient;

    @Mock
    private PublicTokenService publicTokenService;

    @Mock
    private CurrentRequestTokenResolver tokenResolver;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private ApplicationMapper applicationMapper;
    private ApplicationService applicationService;

    private UUID applicationId;
    private UUID jobId;
    private Integer candidateId;

    private static final String TENANT_ID = "tenant-a";
    private static final String OTHER_TENANT_ID = "tenant-b";

    @BeforeEach
    void setUp() {

        applicationMapper = new ApplicationMapper();

        applicationService = new ApplicationService(
                applicationRepository,
                applicationMapper,
                documentServiceClient,
                statusHistoryRepository,
                candidateServiceClient,
                jobServiceClient,
                publicTokenService,
                tokenResolver,
                eventPublisher
        );

        lenient()
                .when(tokenResolver.currentBearerToken())
                .thenReturn(Optional.of("test-token"));

        lenient()
                .when(candidateServiceClient.findCandidate(
                        any(),
                        anyString()
                ))
                .thenReturn(Optional.of(
                        new CandidateSummary(
                                candidateId,
                                "Test Candidate"
                        )
                ));

        lenient()
                .when(jobServiceClient.findJob(
                        any(),
                        anyString()
                ))
                .thenReturn(Optional.of(
                        new JobSummary(
                                jobId,
                                null,
                                "Test Job"
                        )
                ));

        DocumentClientResponse docResponse = new DocumentClientResponse(
                UUID.randomUUID(), "resume.txt", "text/plain", 0L, null);
        lenient().when(documentServiceClient.uploadDocument(
                        any(), any(), any(), any(), any(), any(byte[].class), any()))
                .thenReturn(docResponse);
        lenient().when(documentServiceClient.validateDocumentBelongsToTenant(any(), any()))
                .thenReturn(true);

        applicationId =
                UUID.fromString(
                        "762bb9ae-a48d-4eaf-8704-df3ca8435ea4"
                );

        jobId =
                UUID.fromString(
                        "d9e8141a-2a93-4e3e-8a14-2a6c93055260"
                );

        candidateId = 1;

        authenticateAsTenant(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ============================================================
    // CREATE
    // ============================================================

    @Test
    void create_shouldCreateApplication() {

        CreateApplicationRequest request =
                createRequest();

        when(applicationRepository
                .existsByCandidateIdAndJobIdAndTenantIdAndDuplicateFalse(
                        candidateId,
                        jobId,
                        TENANT_ID
                ))
                .thenReturn(false);

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation -> {

                    Application application =
                            invocation.getArgument(0);

                    ReflectionTestUtils.setField(
                            application,
                            "id",
                            applicationId
                    );

                    return application;
                });

        ApplicationResponse response =
                applicationService.create(request);

        assertNotNull(response);

        verify(applicationRepository)
                .existsByCandidateIdAndJobIdAndTenantIdAndDuplicateFalse(
                        candidateId,
                        jobId,
                        TENANT_ID
                );

        // Called twice: the initial insert (to obtain a real ID for Document
        // Service's ownerId), then again to persist resumeDocumentId once
        // the inline resume has been uploaded.
        verify(applicationRepository, times(2))
                .save(any(Application.class));
    }

    @Test
    void create_shouldAssignAuthenticatedTenant() {

        CreateApplicationRequest request =
                createRequest();

        when(applicationRepository
                .existsByCandidateIdAndJobIdAndTenantIdAndDuplicateFalse(
                        candidateId,
                        jobId,
                        TENANT_ID
                ))
                .thenReturn(false);

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation -> {

                    Application application =
                            invocation.getArgument(0);

                    ReflectionTestUtils.setField(
                            application,
                            "id",
                            applicationId
                    );

                    return application;
                });

        applicationService.create(request);

        verify(applicationRepository, times(2))
                .save(argThat(application ->
                        TENANT_ID.equals(
                                application.getTenantId()
                        )
                ));
    }

    @Test
    void create_withInlineResume_usesTheRealPersistedApplicationIdAsDocumentOwnerId_neverAFakeTempUuid() {

        CreateApplicationRequest request = createRequest();

        when(applicationRepository
                .existsByCandidateIdAndJobIdAndTenantIdAndDuplicateFalse(candidateId, jobId, TENANT_ID))
                .thenReturn(false);

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation -> {
                    Application application = invocation.getArgument(0);
                    if (application.getId() == null) {
                        ReflectionTestUtils.setField(application, "id", applicationId);
                    }
                    return application;
                });

        applicationService.create(request);

        verify(documentServiceClient).uploadDocument(
                eq("APPLICATION"),
                eq(applicationId.toString()),
                eq("RESUME"),
                any(),
                any(),
                any(byte[].class),
                any()
        );
    }

    @Test
    void create_withInlineResume_decodesRealBase64BytesBeforeUploading() {

        CreateApplicationRequest request = createRequest();
        byte[] expectedBytes = java.util.Base64.getDecoder().decode(request.getResume());

        when(applicationRepository
                .existsByCandidateIdAndJobIdAndTenantIdAndDuplicateFalse(candidateId, jobId, TENANT_ID))
                .thenReturn(false);

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation -> {
                    Application application = invocation.getArgument(0);
                    if (application.getId() == null) {
                        ReflectionTestUtils.setField(application, "id", applicationId);
                    }
                    return application;
                });

        applicationService.create(request);

        org.mockito.ArgumentCaptor<byte[]> bytesCaptor = org.mockito.ArgumentCaptor.forClass(byte[].class);
        verify(documentServiceClient).uploadDocument(any(), any(), any(), any(), any(), bytesCaptor.capture(), any());
        assertArrayEquals(expectedBytes, bytesCaptor.getValue());
    }

    @Test
    void create_resumeIsNotValidBase64_throwsIllegalArgumentException_andNothingIsSaved() {

        CreateApplicationRequest request = createRequest();
        request.setResume("not valid base64!!! ###");

        when(applicationRepository
                .existsByCandidateIdAndJobIdAndTenantIdAndDuplicateFalse(candidateId, jobId, TENANT_ID))
                .thenReturn(false);

        assertThrows(IllegalArgumentException.class, () -> applicationService.create(request));

        verify(applicationRepository, never()).save(any());
        verifyNoInteractions(documentServiceClient);
    }

    @Test
    void create_shouldStartWithScreeningStatus() {

        CreateApplicationRequest request =
                createRequest();

        when(applicationRepository
                .existsByCandidateIdAndJobIdAndTenantIdAndDuplicateFalse(
                        candidateId,
                        jobId,
                        TENANT_ID
                ))
                .thenReturn(false);

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation -> {

                    Application application =
                            invocation.getArgument(0);

                    ReflectionTestUtils.setField(
                            application,
                            "id",
                            applicationId
                    );

                    return application;
                });

        ApplicationResponse response =
                applicationService.create(request);

        assertEquals(
                "SCREENING",
                response.getStatus()
        );
    }

    @Test
    void create_shouldRejectDuplicateApplicationWithinSameTenant() {

        CreateApplicationRequest request =
                createRequest();

        when(applicationRepository
                .existsByCandidateIdAndJobIdAndTenantIdAndDuplicateFalse(
                        candidateId,
                        jobId,
                        TENANT_ID
                ))
                .thenReturn(true);

        assertThrows(
                DuplicateApplicationException.class,
                () -> applicationService.create(request)
        );

        verify(applicationRepository, never())
                .save(any(Application.class));
    }

    @Test
    void create_sameCandidateAndJobInDifferentTenant_shouldBeAllowed() {

        authenticateAsTenant(OTHER_TENANT_ID);

        CreateApplicationRequest request =
                createRequest();

        when(applicationRepository
                .existsByCandidateIdAndJobIdAndTenantIdAndDuplicateFalse(
                        candidateId,
                        jobId,
                        OTHER_TENANT_ID
                ))
                .thenReturn(false);

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation -> {

                    Application application =
                            invocation.getArgument(0);

                    ReflectionTestUtils.setField(
                            application,
                            "id",
                            applicationId
                    );

                    return application;
                });

        ApplicationResponse response =
                applicationService.create(request);

        assertNotNull(response);

        verify(applicationRepository)
                .existsByCandidateIdAndJobIdAndTenantIdAndDuplicateFalse(
                        candidateId,
                        jobId,
                        OTHER_TENANT_ID
                );

        verify(applicationRepository, times(2))
                .save(argThat(application ->
                        OTHER_TENANT_ID.equals(
                                application.getTenantId()
                        )
                ));
    }

    // ============================================================
    // GET
    // ============================================================

    @Test
    void getById_shouldReturnApplicationForAuthenticatedTenant() {

        Application application =
                application(
                        ApplicationStatus.SCREENING
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        ApplicationResponse response =
                applicationService.getById(applicationId);

        assertNotNull(response);

        assertEquals(
                ApplicationStatus.SCREENING.name(),
                response.getStatus()
        );

        verify(applicationRepository)
                .findByIdAndTenantId(
                        applicationId,
                        TENANT_ID
                );
    }

    @Test
    void getById_shouldThrowWhenApplicationDoesNotExistForTenant() {

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.empty());

        assertThrows(
                ApplicationNotFoundException.class,
                () -> applicationService.getById(applicationId)
        );
    }

    @Test
    void getById_otherTenantApplication_shouldBeTreatedAsNotFound() {

        authenticateAsTenant(OTHER_TENANT_ID);

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                OTHER_TENANT_ID
        )).thenReturn(Optional.empty());

        assertThrows(
                ApplicationNotFoundException.class,
                () -> applicationService.getById(applicationId)
        );

        verify(applicationRepository)
                .findByIdAndTenantId(
                        applicationId,
                        OTHER_TENANT_ID
                );

        verify(applicationRepository, never())
                .findById(applicationId);
    }

    @Test
    void getAll_shouldReturnOnlyAuthenticatedTenantApplications() {

        Application application =
                application(
                        ApplicationStatus.SCREENING
                );

        when(applicationRepository.findAllByTenantId(
                TENANT_ID
        )).thenReturn(List.of(application));

        List<ApplicationResponse> response =
                applicationService.getAll();

        assertEquals(1, response.size());

        verify(applicationRepository)
                .findAllByTenantId(TENANT_ID);

        verify(applicationRepository, never())
                .findAll();
    }

    // ============================================================
    // TIMELINE
    // ============================================================

    @Test
    void getTimeline_shouldReturnEntriesOldestToNewestWithAllFields() {

        Application application =
                application(
                        ApplicationStatus.SCREENING
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        ApplicationStatusHistory first =
                historyEntry(
                        null,
                        "SCREENING",
                        null,
                        null,
                        null,
                        null,
                        OffsetDateTime.now().minusDays(2)
                );

        ApplicationStatusHistory second =
                historyEntry(
                        "SCREENING",
                        "SCREENING_SELECTED",
                        "screening.select",
                        "Strong technical fit",
                        100,
                        "RECRUITER",
                        OffsetDateTime.now().minusDays(1)
                );

        when(statusHistoryRepository
                .findByTenantIdAndApplicationIdOrderByCreatedAtAsc(
                        TENANT_ID,
                        applicationId
                ))
                .thenReturn(List.of(first, second));

        List<ApplicationTimelineEntryResponse> timeline =
                applicationService.getTimeline(applicationId);

        assertEquals(2, timeline.size());

        assertNull(timeline.get(0).getFromStatus());
        assertEquals("SCREENING", timeline.get(0).getToStatus());

        assertEquals("SCREENING", timeline.get(1).getFromStatus());
        assertEquals("SCREENING_SELECTED", timeline.get(1).getToStatus());
        assertEquals("screening.select", timeline.get(1).getAction());
        assertEquals("Strong technical fit", timeline.get(1).getReason());
        assertEquals(100, timeline.get(1).getActorUserId());
        assertEquals("RECRUITER", timeline.get(1).getActorRole());
        assertEquals(applicationId, timeline.get(1).getApplicationId());
        assertNotNull(timeline.get(1).getCreatedAt());

        assertTrue(
                timeline.get(0).getCreatedAt()
                        .isBefore(timeline.get(1).getCreatedAt())
        );

        verify(applicationRepository)
                .findByIdAndTenantId(applicationId, TENANT_ID);
        verify(statusHistoryRepository)
                .findByTenantIdAndApplicationIdOrderByCreatedAtAsc(
                        TENANT_ID,
                        applicationId
                );
    }

    @Test
    void getTimeline_hidesExistingFeedbackComments_withoutChangingStoredHistory_andKeepsOtherReasons() {

        Application application =
                application(
                        ApplicationStatus.SCREENING
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        // Rows written before P1 step 3, when scorecard comments were sent as the reason.
        ApplicationStatusHistory l1 = historyEntry(
                "L1_SCHEDULE", "L1_FEEDBACK", "l1.feedback",
                "Panelist A private comment", 21, "INTERVIEW_PANELIST",
                OffsetDateTime.now().minusDays(3));
        ApplicationStatusHistory l2 = historyEntry(
                "L2_SCHEDULE", "L2_FEEDBACK", "l2.feedback",
                "Panelist B private comment", 22, "INTERVIEW_PANELIST",
                OffsetDateTime.now().minusDays(2));
        ApplicationStatusHistory rejected = historyEntry(
                "L1_FEEDBACK", "L1_REJECTED", "l1.reject",
                "Insufficient depth", 100, "RECRUITER",
                OffsetDateTime.now().minusDays(1));

        when(statusHistoryRepository
                .findByTenantIdAndApplicationIdOrderByCreatedAtAsc(TENANT_ID, applicationId))
                .thenReturn(List.of(l1, l2, rejected));

        List<ApplicationTimelineEntryResponse> timeline =
                applicationService.getTimeline(applicationId);

        assertNull(timeline.get(0).getReason());
        assertNull(timeline.get(1).getReason());
        assertEquals("l1.feedback", timeline.get(0).getAction());
        assertEquals("L2_FEEDBACK", timeline.get(1).getToStatus());
        assertEquals("Insufficient depth", timeline.get(2).getReason());

        assertEquals("Panelist A private comment", l1.getReason());
        assertEquals("Panelist B private comment", l2.getReason());
        verify(statusHistoryRepository, never()).save(any());
    }

    @Test
    void getTimeline_whenApplicationMissing_shouldThrowNotFound() {

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.empty());

        assertThrows(
                ApplicationNotFoundException.class,
                () -> applicationService.getTimeline(applicationId)
        );

        verify(statusHistoryRepository, never())
                .findByTenantIdAndApplicationIdOrderByCreatedAtAsc(
                        any(),
                        any()
                );
    }

    @Test
    void getTimeline_crossTenantApplication_shouldBeTreatedAsNotFound() {

        authenticateAsTenant(OTHER_TENANT_ID);

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                OTHER_TENANT_ID
        )).thenReturn(Optional.empty());

        assertThrows(
                ApplicationNotFoundException.class,
                () -> applicationService.getTimeline(applicationId)
        );

        verify(applicationRepository)
                .findByIdAndTenantId(applicationId, OTHER_TENANT_ID);

        verify(statusHistoryRepository, never())
                .findByTenantIdAndApplicationIdOrderByCreatedAtAsc(
                        any(),
                        any()
                );
    }

    @Test
    void getTimeline_whenNoHistory_shouldReturnEmptyList() {

        Application application =
                application(
                        ApplicationStatus.SCREENING
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        when(statusHistoryRepository
                .findByTenantIdAndApplicationIdOrderByCreatedAtAsc(
                        TENANT_ID,
                        applicationId
                ))
                .thenReturn(List.of());

        List<ApplicationTimelineEntryResponse> timeline =
                applicationService.getTimeline(applicationId);

        assertNotNull(timeline);
        assertTrue(timeline.isEmpty());
    }

    private ApplicationStatusHistory historyEntry(
            String fromStatus,
            String toStatus,
            String action,
            String reason,
            Integer actorUserId,
            String actorRole,
            OffsetDateTime createdAt
    ) {

        ApplicationStatusHistory history =
                new ApplicationStatusHistory(
                        applicationId,
                        TENANT_ID,
                        fromStatus,
                        toStatus,
                        action,
                        reason,
                        actorUserId,
                        actorRole,
                        null
                );

        ReflectionTestUtils.setField(
                history,
                "id",
                UUID.randomUUID()
        );

        ReflectionTestUtils.setField(
                history,
                "createdAt",
                createdAt
        );

        return history;
    }

    // ============================================================
    // LEGACY STATUS WORKFLOW
    // ============================================================

    @Test
    void updateStatus_shouldAllowValidStatusTransition() {

        /*
         * L1_FEEDBACK -> L1_SELECTED requires
         * INTERVIEW_FEEDBACK.
         */
        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.feedback",
                "job.manage"
        );

        Application application =
                application(
                        ApplicationStatus.L1_FEEDBACK
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        ApplicationResponse response =
                applicationService.updateStatus(
                        applicationId,
                        ApplicationStatus.L1_SELECTED,
                        null
                );

        assertEquals(
                ApplicationStatus.L1_SELECTED.name(),
                response.getStatus()
        );
    }

    @Test
    void updateStatus_shouldRejectInvalidStatusTransition() {

        Application application =
                application(
                        ApplicationStatus.SCREENING
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        assertThrows(
                InvalidStatusTransitionException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        ApplicationStatus.L1_SCHEDULE,
                        null
                )
        );

        verify(applicationRepository, never())
                .save(any(Application.class));
    }

    @Test
    void updateStatus_withoutRequiredPermission_shouldBeRejected() {

        /*
         * No permissions are supplied.
         */
        authenticateAsTenant(TENANT_ID);

        Application application =
                application(
                        ApplicationStatus.L1_FEEDBACK
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        assertThrows(
                ApplicationPermissionDeniedException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        ApplicationStatus.L1_SELECTED,
                        null
                )
        );

        verify(applicationRepository, never())
                .save(any(Application.class));
    }

    @Test
    void updateStatus_otherTenantApplication_shouldBeRejected() {

        authenticateAsTenantWithPermissions(
                OTHER_TENANT_ID,
                "interview.feedback"
        );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                OTHER_TENANT_ID
        )).thenReturn(Optional.empty());

        assertThrows(
                ApplicationNotFoundException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        ApplicationStatus.L1_SELECTED,
                        null
                )
        );

        verify(applicationRepository, never())
                .save(any(Application.class));
    }

    // ============================================================
    // ACTION WORKFLOW
    // ============================================================

    @Test
    void action_l1Select_shouldMoveToL1Selected() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.feedback",
                "job.manage"
        );

        Application application =
                application(
                        ApplicationStatus.L1_FEEDBACK
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        ApplicationResponse response =
                applicationService.updateStatus(
                        applicationId,
                        "l1.select",
                        null
                );

        assertEquals(
                ApplicationStatus.L1_SELECTED.name(),
                response.getStatus()
        );

        verify(applicationRepository)
                .save(application);
    }

    @Test
    void action_l1Select_withoutPermission_shouldBeRejected() {

        authenticateAsTenant(TENANT_ID);

        Application application =
                application(
                        ApplicationStatus.L1_FEEDBACK
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        assertThrows(
                ApplicationPermissionDeniedException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        "l1.select",
                        null
                )
        );

        verify(applicationRepository, never())
                .save(any(Application.class));
    }

    @Test
    void action_l1Reject_shouldMoveToL1RejectedWithReason() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.feedback",
                "job.manage"
        );

        Application application =
                application(
                        ApplicationStatus.L1_FEEDBACK
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        ApplicationResponse response =
                applicationService.updateStatus(
                        applicationId,
                        "l1.reject",
                        "Insufficient technical experience"
                );

        assertEquals(
                ApplicationStatus.L1_REJECTED.name(),
                response.getStatus()
        );

        verify(applicationRepository)
                .save(application);
    }

    @Test
    void action_l1Reject_shouldRequireReason() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.feedback",
                "job.manage"
        );

        Application application =
                application(
                        ApplicationStatus.L1_FEEDBACK
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        assertThrows(
                InvalidStatusTransitionException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        "l1.reject",
                        null
                )
        );

        verify(applicationRepository, never())
                .save(any(Application.class));
    }

    @Test
    void action_l1Reject_shouldRejectBlankReason() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.feedback",
                "job.manage"
        );

        Application application =
                application(
                        ApplicationStatus.L1_FEEDBACK
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        assertThrows(
                InvalidStatusTransitionException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        "l1.reject",
                        "   "
                )
        );

        verify(applicationRepository, never())
                .save(any(Application.class));
    }

    @Test
    void action_invalidTransition_shouldBeRejected() {

        /*
         * SCREENING -> l1.select is not a valid graph transition.
         *
         * Permission is irrelevant because the workflow transition
         * itself is invalid.
         */
        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.feedback"
        );

        Application application =
                application(
                        ApplicationStatus.SCREENING
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        assertThrows(
                InvalidStatusTransitionException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        "l1.select",
                        null
                )
        );

        verify(applicationRepository, never())
                .save(any(Application.class));
    }

    @Test
    void action_unknownAction_shouldBeRejected() {

        assertThrows(
                InvalidStatusTransitionException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        "invalid.action",
                        null
                )
        );

        verifyNoInteractions(applicationRepository);
    }

    @Test
    void action_pipelineHold_shouldRequireReason() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "candidate.move"
        );

        Application application =
                application(
                        ApplicationStatus.SCREENING
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        assertThrows(
                InvalidStatusTransitionException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        "pipeline.hold",
                        null
                )
        );

        verify(applicationRepository, never())
                .save(any(Application.class));
    }

    @Test
    void action_pipelineHold_shouldMoveToHoldWithReason() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "candidate.move"
        );

        Application application =
                application(
                        ApplicationStatus.SCREENING
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        ApplicationResponse response =
                applicationService.updateStatus(
                        applicationId,
                        "pipeline.hold",
                        "Waiting for candidate response"
                );

        assertEquals(
                ApplicationStatus.HOLD.name(),
                response.getStatus()
        );

        verify(applicationRepository)
                .save(application);
    }

    @Test
    void action_pipelineHold_withoutPermission_shouldBeRejected() {

        authenticateAsTenant(TENANT_ID);

        Application application =
                application(
                        ApplicationStatus.SCREENING
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        assertThrows(
                ApplicationPermissionDeniedException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        "pipeline.hold",
                        "Waiting for candidate response"
                )
        );

        verify(applicationRepository, never())
                .save(any(Application.class));
    }

    @Test
    void action_pipelineResume_shouldMoveToScreening() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "candidate.move"
        );

        Application application =
                application(
                        ApplicationStatus.HOLD
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        ApplicationResponse response =
                applicationService.updateStatus(
                        applicationId,
                        "pipeline.resume",
                        null
                );

        assertEquals(
                ApplicationStatus.SCREENING.name(),
                response.getStatus()
        );
    }

    @Test
    void action_pipelineResume_withoutPermission_shouldBeRejected() {

        authenticateAsTenant(TENANT_ID);

        Application application =
                application(
                        ApplicationStatus.HOLD
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        assertThrows(
                ApplicationPermissionDeniedException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        "pipeline.resume",
                        null
                )
        );

        verify(applicationRepository, never())
                .save(any(Application.class));
    }

    @Test
    void action_offerReject_shouldRequireReason() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "offer.manage"
        );

        Application application =
                application(
                        ApplicationStatus.SELECTED
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        assertThrows(
                InvalidStatusTransitionException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        "offer.reject",
                        null
                )
        );

        verify(applicationRepository, never())
                .save(any(Application.class));
    }

    @Test
    void action_offerReject_withoutPermission_shouldBeRejected() {

        authenticateAsTenant(TENANT_ID);

        Application application =
                application(
                        ApplicationStatus.SELECTED
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        assertThrows(
                ApplicationPermissionDeniedException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        "offer.reject",
                        "Candidate rejected offer"
                )
        );

        verify(applicationRepository, never())
                .save(any(Application.class));
    }

    // ============================================================
    // AUTHENTICATION / TENANT
    // ============================================================

    @Test
    void getAll_withoutAuthenticatedUser_shouldBeRejected() {

        SecurityContextHolder.clearContext();

        assertThrows(
                IllegalStateException.class,
                () -> applicationService.getAll()
        );

        verifyNoInteractions(applicationRepository);
    }

    @Test
    void create_withoutTenant_shouldBeRejected() {

        authenticateAsTenant(" ");

        CreateApplicationRequest request =
                createRequest();

        assertThrows(
                IllegalStateException.class,
                () -> applicationService.create(request)
        );

        verifyNoInteractions(applicationRepository);
    }

    // ============================================================
    // PERMISSION MATRIX
    // ============================================================

    @Test
    void action_l2Select_shouldRequireInterviewFeedbackPermission() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.feedback",
                "job.manage"
        );

        Application application =
                application(
                        ApplicationStatus.L2_FEEDBACK
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        ApplicationResponse response =
                applicationService.updateStatus(
                        applicationId,
                        "l2.select",
                        null
                );

        assertEquals(
                ApplicationStatus.L2_SELECTED.name(),
                response.getStatus()
        );
    }

    @Test
    void action_l2Schedule_shouldRequireInterviewSchedulePermission() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.schedule"
        );

        Application application =
                application(
                        ApplicationStatus.L1_SELECTED
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        ApplicationResponse response =
                applicationService.updateStatus(
                        applicationId,
                        "l2.schedule",
                        null
                );

        assertEquals(
                ApplicationStatus.L2_SCHEDULE.name(),
                response.getStatus()
        );
    }

    @Test
    void action_l2Schedule_withoutPermission_shouldBeRejected() {

        authenticateAsTenant(
                TENANT_ID
        );

        Application application =
                application(
                        ApplicationStatus.L1_SELECTED
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        assertThrows(
                ApplicationPermissionDeniedException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        "l2.schedule",
                        null
                )
        );

        verify(applicationRepository, never())
                .save(any(Application.class));
    }

    @Test
    void action_negotiationStart_shouldRequireCandidateNegotiatePermission() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "candidate.negotiate"
        );

        Application application =
                application(
                        ApplicationStatus.HR_ROUND
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        ApplicationResponse response =
                applicationService.updateStatus(
                        applicationId,
                        "negotiation.start",
                        null
                );

        assertEquals(
                ApplicationStatus.NEGOTIATION.name(),
                response.getStatus()
        );
    }

    @Test
    void action_offerReject_withPermission_shouldMoveToOfferRejected() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "offer.manage"
        );

        Application application =
                application(
                        ApplicationStatus.SELECTED
                );

        when(applicationRepository.findByIdAndTenantId(
                applicationId,
                TENANT_ID
        )).thenReturn(Optional.of(application));

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        ApplicationResponse response =
                applicationService.updateStatus(
                        applicationId,
                        "offer.reject",
                        "Offer terms rejected"
                );

        assertEquals(
                ApplicationStatus.OFFER_REJECTED.name(),
                response.getStatus()
        );
    }

    // ============================================================
    // HELPERS
    // ============================================================

    private void authenticateAsTenant(
            String tenantId
    ) {

        authenticateAsTenantWithPermissions(
                tenantId
        );
    }

    private void authenticateAsTenantWithPermissions(
            String tenantId,
            String... permissions
    ) {

        AuthenticatedUser authenticatedUser =
                new AuthenticatedUser(
                        100,
                        "test.user",
                        "RECRUITER",
                        tenantId,
                        Set.of(permissions)
                );

        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(
                        authenticatedUser,
                        null,
                        List.of()
                );

        SecurityContextHolder
                .getContext()
                .setAuthentication(authentication);
    }

    private CreateApplicationRequest createRequest() {

        CreateApplicationRequest request =
                new CreateApplicationRequest();

        request.setCandidateId(candidateId);
        request.setJobId(jobId);
        request.setSource("PORTAL");
        request.setResume(java.util.Base64.getEncoder().encodeToString("test resume content".getBytes()));

        request.setAnswers(
                "{\"experience\":\"2 years\"}"
        );

        request.setLogistics(
                "{\"location\":\"Bangalore\"}"
        );

        return request;
    }

    private Application application(
            ApplicationStatus status
    ) {

        Application application =
                new Application();

        ReflectionTestUtils.setField(
                application,
                "id",
                applicationId
        );

        application.setTenantId(TENANT_ID);
        application.setCandidateId(candidateId);
        application.setJobId(jobId);
        application.setSource("PORTAL");
        application.setStatus(status.name());
        application.setResumePresent(false);
        application.setDuplicate(false);

        return application;
    }

    // ============================================================
    // STEP 3 REGRESSION: STATUS TRANSITION REASON ENFORCEMENT
    // ============================================================

    /*
     * Reason-required transitions used in Cases A–H:
     *
     *   l1.reject   : L1_FEEDBACK → L1_REJECTED   reasonRequired = true
     *   l1.select   : L1_FEEDBACK → L1_SELECTED   reasonRequired = false
     *
     * Direct-status equivalents:
     *   status = L1_REJECTED  (reason-required via direct path)
     *   status = L1_SELECTED  (no reason required via direct path)
     *
     * Invalid direct:
     *   status = L1_SCHEDULE  from SCREENING (not in transition table)
     *
     * Permission gating:
     *   interview.feedback  required for L1_FEEDBACK actions
     */

    /**
     * CASE A: Action-based reason-required transition WITH reason → SUCCESS.
     */
    @Test
    void caseA_actionBased_reasonRequired_withReason_succeeds() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.feedback",
                "job.manage"
        );

        Application application = application(ApplicationStatus.L1_FEEDBACK);

        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));
        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        ApplicationResponse response = applicationService.updateStatus(
                applicationId,
                "l1.reject",
                "Candidate does not meet the technical bar"
        );

        assertEquals(ApplicationStatus.L1_REJECTED.name(), response.getStatus());
    }

    /**
     * CASE B: Action-based reason-required transition WITHOUT reason → REJECTED.
     */
    @Test
    void caseB_actionBased_reasonRequired_withoutReason_rejected() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.feedback",
                "job.manage"
        );

        Application application = application(ApplicationStatus.L1_FEEDBACK);

        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));

        assertThrows(
                InvalidStatusTransitionException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        "l1.reject",
                        null
                )
        );

        verify(applicationRepository, never()).save(any(Application.class));
    }

    /**
     * CASE C: Direct status transition to a reason-required status WITHOUT reason → REJECTED.
     *
     * This is the gap that existed before the fix: the direct path bypassed validateReason().
     */
    @Test
    void caseC_directStatus_reasonRequired_withoutReason_rejected() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.feedback",
                "job.manage"
        );

        Application application = application(ApplicationStatus.L1_FEEDBACK);

        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));

        assertThrows(
                InvalidStatusTransitionException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        ApplicationStatus.L1_REJECTED,
                        null      // no reason — must be rejected
                )
        );

        verify(applicationRepository, never()).save(any(Application.class));
    }

    /**
     * CASE D: Direct status transition to a reason-required status WITH reason → SUCCESS.
     */
    @Test
    void caseD_directStatus_reasonRequired_withReason_succeeds() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.feedback",
                "job.manage"
        );

        Application application = application(ApplicationStatus.L1_FEEDBACK);

        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));
        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        ApplicationResponse response = applicationService.updateStatus(
                applicationId,
                ApplicationStatus.L1_REJECTED,
                "Candidate does not meet the technical bar"
        );

        assertEquals(ApplicationStatus.L1_REJECTED.name(), response.getStatus());
    }

    /**
     * CASE E: Invalid direct status transition → REJECTED.
     *
     * SCREENING → L1_SCHEDULE has no entry in the transition table.
     */
    @Test
    void caseE_directStatus_invalidTransition_rejected() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.schedule"
        );

        Application application = application(ApplicationStatus.SCREENING);

        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));

        assertThrows(
                InvalidStatusTransitionException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        ApplicationStatus.L1_SCHEDULE,
                        null
                )
        );

        verify(applicationRepository, never()).save(any(Application.class));
    }

    /**
     * CASE F: Insufficient permission → REJECTED.
     *
     * User has candidate.screen but not interview.feedback,
     * so l1.reject must be denied.
     */
    @Test
    void caseF_insufficientPermission_rejected() {

        // candidate.screen does not grant interview.feedback
        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "candidate.screen"
        );

        Application application = application(ApplicationStatus.L1_FEEDBACK);

        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));

        assertThrows(
                ApplicationPermissionDeniedException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        "l1.reject",
                        "Some reason"
                )
        );

        verify(applicationRepository, never()).save(any(Application.class));
    }

    /**
     * CASE G: Successful transition creates exactly one status-history record
     * with the correct reason.
     */
    @Test
    void caseG_successfulTransition_createsExactlyOneHistoryRecord_withCorrectReason() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.feedback",
                "job.manage"
        );

        Application application = application(ApplicationStatus.L1_FEEDBACK);
        String expectedReason = "Strong performance across all dimensions";

        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));
        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        applicationService.updateStatus(
                applicationId,
                "l1.reject",
                expectedReason
        );

        // Exactly one history record must be written.
        verify(statusHistoryRepository, times(1))
                .save(argThat(history ->
                        expectedReason.equals(history.getReason())
                        && "L1_REJECTED".equals(history.getToStatus())
                        && "L1_FEEDBACK".equals(history.getFromStatus())
                        && "l1.reject".equals(history.getAction())
                ));
    }

    /**
     * CASE H: Successful transition publishes the expected status-change event.
     *
     * Event must contain: applicationId, tenantId, fromStatus, toStatus, action, actorUserId.
     */
    @Test
    void caseH_successfulTransition_publishesStatusChangedEvent() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.feedback",
                "job.manage"
        );

        Application application = application(ApplicationStatus.L1_FEEDBACK);

        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));
        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        applicationService.updateStatus(
                applicationId,
                "l1.reject",
                "Below expectations"
        );

        org.mockito.ArgumentCaptor<com.handigital.talenthiring.applicationservice.event.ApplicationStatusChangedEvent> captor =
                org.mockito.ArgumentCaptor.forClass(com.handigital.talenthiring.applicationservice.event.ApplicationStatusChangedEvent.class);
        verify(eventPublisher, times(1)).publishEvent(captor.capture());
        com.handigital.talenthiring.applicationservice.event.ApplicationStatusChangedEvent ev = captor.getValue();
        assertEquals(applicationId, ev.applicationId());
        assertEquals(TENANT_ID, ev.tenantId());
        assertEquals("L1_FEEDBACK", ev.fromStatus());
        assertEquals("L1_REJECTED", ev.toStatus());
        assertEquals("l1.reject", ev.action());
        assertNotNull(ev.actorUserId());
    }

    /**
     * CASE G (direct-status variant):
     * Successful direct-status transition also creates one history record
     * with the correct reason — proving the fix applies to both API paths.
     */
    @Test
    void caseG_directStatus_successfulTransition_createsHistoryRecordWithReason() {

        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.feedback",
                "job.manage"
        );

        Application application = application(ApplicationStatus.L1_FEEDBACK);
        String expectedReason = "Direct-status rejection reason";

        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));
        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        applicationService.updateStatus(
                applicationId,
                ApplicationStatus.L1_REJECTED,
                expectedReason
        );

        verify(statusHistoryRepository, times(1))
                .save(argThat(history ->
                        expectedReason.equals(history.getReason())
                        && "L1_REJECTED".equals(history.getToStatus())
                        && "L1_FEEDBACK".equals(history.getFromStatus())
                ));
    }

    // ============================================================
    // BULK STATUS
    // ============================================================

    /*
     * Transitions used below:
     *   SCREENING   → SCREENING_SELECTED  candidate.screen, no reason
     *   SCREENING   → SCREEN_REJECTED     candidate.screen, reason required
     *   L1_FEEDBACK → SCREENING_SELECTED  not in the transition table
     */

    private Application applicationWithId(
            UUID id,
            ApplicationStatus status
    ) {

        Application application = application(status);

        ReflectionTestUtils.setField(application, "id", id);

        return application;
    }

    private void stubBulkLoad(Application... applications) {

        when(applicationRepository.findAllByTenantIdAndIdIn(eq(TENANT_ID), anyList()))
                .thenReturn(List.of(applications));

        for (Application application : applications) {
            lenient()
                    .when(applicationRepository.findByIdAndTenantId(
                            application.getId(),
                            TENANT_ID
                    ))
                    .thenReturn(Optional.of(application));
        }

        lenient()
                .when(applicationRepository.save(any(Application.class)))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void bulkUpdateStatus_movesEligible_skipsIneligibleAndMissing_countsUnchanged() {

        authenticateAsTenantWithPermissions(TENANT_ID, "candidate.screen");

        UUID eligibleId = UUID.randomUUID();
        UUID ineligibleId = UUID.randomUUID();
        UUID alreadyThereId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();

        Application eligible = applicationWithId(eligibleId, ApplicationStatus.SCREENING);
        Application ineligible = applicationWithId(ineligibleId, ApplicationStatus.L1_FEEDBACK);
        Application alreadyThere = applicationWithId(alreadyThereId, ApplicationStatus.SCREENING_SELECTED);

        stubBulkLoad(eligible, ineligible, alreadyThere);

        java.util.Map<String, Object> result = applicationService.bulkUpdateStatus(
                List.of(eligibleId, ineligibleId, alreadyThereId, missingId),
                "SCREENING_SELECTED"
        );

        assertEquals(1, result.get("affected"));
        assertEquals(1, result.get("unchanged"));

        @SuppressWarnings("unchecked")
        List<java.util.Map<String, Object>> skipped =
                (List<java.util.Map<String, Object>>) result.get("skipped");

        assertEquals(2, skipped.size());
        assertEquals(ineligibleId, skipped.get(0).get("id"));
        assertTrue(skipped.get(0).get("reason").toString().contains("Invalid application status transition"));
        assertEquals(missingId, skipped.get(1).get("id"));
        assertEquals("Application not found", skipped.get(1).get("reason"));

        assertEquals("SCREENING_SELECTED", eligible.getStatus());
        assertEquals("L1_FEEDBACK", ineligible.getStatus());

        verify(applicationRepository, times(1)).save(any(Application.class));
        verify(statusHistoryRepository, times(1)).save(any(ApplicationStatusHistory.class));
    }

    @Test
    void bulkUpdateStatus_reasonRequiredTarget_isSkippedNotApplied() {

        authenticateAsTenantWithPermissions(TENANT_ID, "candidate.screen");

        UUID id = UUID.randomUUID();
        Application screening = applicationWithId(id, ApplicationStatus.SCREENING);

        stubBulkLoad(screening);

        java.util.Map<String, Object> result = applicationService.bulkUpdateStatus(
                List.of(id),
                "SCREEN_REJECTED"
        );

        assertEquals(0, result.get("affected"));
        assertEquals(1, ((List<?>) result.get("skipped")).size());
        assertEquals("SCREENING", screening.getStatus());
        verify(applicationRepository, never()).save(any(Application.class));
    }

    @Test
    void bulkUpdateStatus_withoutTransitionPermission_isSkippedNotApplied() {

        authenticateAsTenantWithPermissions(TENANT_ID, "candidate.view");

        UUID id = UUID.randomUUID();
        Application screening = applicationWithId(id, ApplicationStatus.SCREENING);

        stubBulkLoad(screening);

        java.util.Map<String, Object> result = applicationService.bulkUpdateStatus(
                List.of(id),
                "SCREENING_SELECTED"
        );

        assertEquals(0, result.get("affected"));

        @SuppressWarnings("unchecked")
        List<java.util.Map<String, Object>> skipped =
                (List<java.util.Map<String, Object>>) result.get("skipped");

        assertTrue(skipped.get(0).get("reason").toString().contains("candidate.screen"));
        assertEquals("SCREENING", screening.getStatus());
        verify(applicationRepository, never()).save(any(Application.class));
    }

    @Test
    void bulkUpdateStatus_isTenantScoped() {

        authenticateAsTenantWithPermissions(OTHER_TENANT_ID, "candidate.screen");

        UUID id = UUID.randomUUID();

        when(applicationRepository.findAllByTenantIdAndIdIn(eq(OTHER_TENANT_ID), anyList()))
                .thenReturn(List.of());

        java.util.Map<String, Object> result = applicationService.bulkUpdateStatus(
                List.of(id),
                "SCREENING_SELECTED"
        );

        assertEquals(0, result.get("affected"));
        assertEquals(1, ((List<?>) result.get("skipped")).size());
        verify(applicationRepository, never()).findAllByTenantIdAndIdIn(eq(TENANT_ID), anyList());
        verify(applicationRepository, never()).save(any(Application.class));
    }

    @Test
    void bulkUpdateStatus_rejectsEmptySelection() {

        assertThrows(
                IllegalArgumentException.class,
                () -> applicationService.bulkUpdateStatus(List.of(), "SCREENING_SELECTED")
        );
    }

    @Test
    void bulkUpdateStatus_rejectsUnknownTargetStatus() {

        assertThrows(
                InvalidStatusTransitionException.class,
                () -> applicationService.bulkUpdateStatus(
                        List.of(UUID.randomUUID()),
                        "L1-SELECTED"
                )
        );

        verify(applicationRepository, never()).findAllByTenantIdAndIdIn(any(), anyList());
    }

    @Test
    void bulkUpdateStatus_rejectsOversizedSelection() {

        List<UUID> tooMany = java.util.stream.Stream
                .generate(UUID::randomUUID)
                .limit(ApplicationService.MAX_BULK_APPLICATIONS + 1L)
                .toList();

        assertThrows(
                IllegalArgumentException.class,
                () -> applicationService.bulkUpdateStatus(tooMany, "SCREENING_SELECTED")
        );
    }

    @Test
    void updateStatus_alreadyAtTargetStatus_returnsSuccessIdempotently() {
        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.schedule"
        );

        Application application = application(ApplicationStatus.L1_SCHEDULE);

        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));

        ApplicationResponse response = applicationService.updateStatus(
                applicationId,
                ApplicationStatusTransition.Action.L1_SCHEDULE,
                null
        );

        assertNotNull(response);
        assertEquals(ApplicationStatus.L1_SCHEDULE.name(), response.getStatus());
        verify(applicationRepository, never()).save(any(Application.class));
        verify(statusHistoryRepository, never()).save(any());
    }

    @Test
    void updateStatus_alreadyAtTargetStatus_withoutPermission_isRejectedWith403() {
        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "candidate.view"
        );

        Application application = application(ApplicationStatus.L1_SCHEDULE);

        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));

        assertThrows(
                ApplicationPermissionDeniedException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        ApplicationStatusTransition.Action.L1_SCHEDULE,
                        null
                )
        );

        verify(applicationRepository, never()).save(any(Application.class));
    }

    @Test
    void action_l1Schedule_fromCandidateReschedule_withPermission_movesToL1Schedule() {
        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.schedule"
        );

        Application application = application(ApplicationStatus.CANDIDATE_RESCHEDULE);

        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));
        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ApplicationResponse response = applicationService.updateStatus(
                applicationId,
                ApplicationStatusTransition.Action.L1_SCHEDULE,
                null
        );

        assertNotNull(response);
        assertEquals(ApplicationStatus.L1_SCHEDULE.name(), response.getStatus());
        verify(applicationRepository).save(any(Application.class));
    }

    @Test
    void action_l1Schedule_fromPanelReschedule_withPermission_movesToL1Schedule() {
        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.schedule"
        );

        Application application = application(ApplicationStatus.PANEL_RESCHEDULE);

        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));
        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ApplicationResponse response = applicationService.updateStatus(
                applicationId,
                ApplicationStatusTransition.Action.L1_SCHEDULE,
                null
        );

        assertNotNull(response);
        assertEquals(ApplicationStatus.L1_SCHEDULE.name(), response.getStatus());
        verify(applicationRepository).save(any(Application.class));
    }

    @Test
    void action_l2Schedule_fromCandidateReschedule_withPriorL2History_movesToL2Schedule() {
        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.schedule"
        );

        Application application = application(ApplicationStatus.CANDIDATE_RESCHEDULE);
        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));
        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ApplicationStatusHistory historyEntry = new ApplicationStatusHistory(
                applicationId,
                TENANT_ID,
                "L2_SCHEDULE",
                "CANDIDATE_RESCHEDULE",
                "interview.candidate_reschedule",
                null,
                1,
                "RECRUITER",
                null
        );
        when(statusHistoryRepository.findByTenantIdAndApplicationIdOrderByCreatedAtAsc(TENANT_ID, applicationId))
                .thenReturn(List.of(historyEntry));

        ApplicationResponse response = applicationService.updateStatus(
                applicationId,
                ApplicationStatusTransition.Action.L2_SCHEDULE,
                null
        );

        assertNotNull(response);
        assertEquals(ApplicationStatus.L2_SCHEDULE.name(), response.getStatus());
        verify(applicationRepository).save(any(Application.class));
    }

    @Test
    void action_l2Schedule_fromPanelReschedule_withPriorL2History_movesToL2Schedule() {
        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.schedule"
        );

        Application application = application(ApplicationStatus.PANEL_RESCHEDULE);
        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));
        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ApplicationStatusHistory historyEntry = new ApplicationStatusHistory(
                applicationId,
                TENANT_ID,
                "L2_SCHEDULE",
                "PANEL_RESCHEDULE",
                "interview.panel_reschedule",
                null,
                1,
                "RECRUITER",
                null
        );
        when(statusHistoryRepository.findByTenantIdAndApplicationIdOrderByCreatedAtAsc(TENANT_ID, applicationId))
                .thenReturn(List.of(historyEntry));

        ApplicationResponse response = applicationService.updateStatus(
                applicationId,
                ApplicationStatusTransition.Action.L2_SCHEDULE,
                null
        );

        assertNotNull(response);
        assertEquals(ApplicationStatus.L2_SCHEDULE.name(), response.getStatus());
        verify(applicationRepository).save(any(Application.class));
    }

    @Test
    void action_l2Schedule_fromCandidateReschedule_withPriorL1History_isRejected() {
        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.schedule"
        );

        Application application = application(ApplicationStatus.CANDIDATE_RESCHEDULE);
        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));

        ApplicationStatusHistory historyEntry = new ApplicationStatusHistory(
                applicationId,
                TENANT_ID,
                "L1_SCHEDULE",
                "CANDIDATE_RESCHEDULE",
                "interview.candidate_reschedule",
                null,
                1,
                "RECRUITER",
                null
        );
        when(statusHistoryRepository.findByTenantIdAndApplicationIdOrderByCreatedAtAsc(TENANT_ID, applicationId))
                .thenReturn(List.of(historyEntry));

        assertThrows(
                InvalidStatusTransitionException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        ApplicationStatusTransition.Action.L2_SCHEDULE,
                        null
                )
        );

        verify(applicationRepository, never()).save(any(Application.class));
    }

    @Test
    void action_l1Schedule_fromCandidateReschedule_withPriorL2History_isRejected() {
        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.schedule"
        );

        Application application = application(ApplicationStatus.CANDIDATE_RESCHEDULE);
        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));

        ApplicationStatusHistory historyEntry = new ApplicationStatusHistory(
                applicationId,
                TENANT_ID,
                "L2_SCHEDULE",
                "CANDIDATE_RESCHEDULE",
                "interview.candidate_reschedule",
                null,
                1,
                "RECRUITER",
                null
        );
        when(statusHistoryRepository.findByTenantIdAndApplicationIdOrderByCreatedAtAsc(TENANT_ID, applicationId))
                .thenReturn(List.of(historyEntry));

        assertThrows(
                InvalidStatusTransitionException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        ApplicationStatusTransition.Action.L1_SCHEDULE,
                        null
                )
        );

        verify(applicationRepository, never()).save(any(Application.class));
    }

    @Test
    void action_l1Schedule_fromCandidateReschedule_withoutPermission_isRejectedWith403() {
        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "candidate.view"
        );

        Application application = application(ApplicationStatus.CANDIDATE_RESCHEDULE);
        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));

        assertThrows(
                ApplicationPermissionDeniedException.class,
                () -> applicationService.updateStatus(
                        applicationId,
                        ApplicationStatusTransition.Action.L1_SCHEDULE,
                        null
                )
        );

        verify(applicationRepository, never()).save(any(Application.class));
    }

    @Test
    void getAvailableActions_inCandidateReschedule_withPriorL1_offersL1ScheduleAndNotL2Schedule() {
        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.schedule",
                "interview.feedback",
                "pipeline.move"
        );

        Application application = application(ApplicationStatus.CANDIDATE_RESCHEDULE);
        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));

        ApplicationStatusHistory historyEntry = new ApplicationStatusHistory(
                applicationId,
                TENANT_ID,
                "L1_SCHEDULE",
                "CANDIDATE_RESCHEDULE",
                "interview.candidate_reschedule",
                null,
                1,
                "RECRUITER",
                null
        );
        when(statusHistoryRepository.findByTenantIdAndApplicationIdOrderByCreatedAtAsc(TENANT_ID, applicationId))
                .thenReturn(List.of(historyEntry));

        List<java.util.Map<String, Object>> actions = applicationService.getAvailableActions(applicationId);

        List<String> actionNames = actions.stream()
                .map(a -> (String) a.get("action"))
                .toList();

        assertTrue(actionNames.contains("l1.schedule"));
        assertFalse(actionNames.contains("l2.schedule"));
    }

    @Test
    void getAvailableActions_inCandidateReschedule_withPriorL2_offersL2ScheduleAndNotL1Schedule() {
        authenticateAsTenantWithPermissions(
                TENANT_ID,
                "interview.schedule",
                "interview.feedback",
                "pipeline.move"
        );

        Application application = application(ApplicationStatus.CANDIDATE_RESCHEDULE);
        when(applicationRepository.findByIdAndTenantId(applicationId, TENANT_ID))
                .thenReturn(Optional.of(application));

        ApplicationStatusHistory historyEntry = new ApplicationStatusHistory(
                applicationId,
                TENANT_ID,
                "L2_SCHEDULE",
                "CANDIDATE_RESCHEDULE",
                "interview.candidate_reschedule",
                null,
                1,
                "RECRUITER",
                null
        );
        when(statusHistoryRepository.findByTenantIdAndApplicationIdOrderByCreatedAtAsc(TENANT_ID, applicationId))
                .thenReturn(List.of(historyEntry));

        List<java.util.Map<String, Object>> actions = applicationService.getAvailableActions(applicationId);

        List<String> actionNames = actions.stream()
                .map(a -> (String) a.get("action"))
                .toList();

        assertTrue(actionNames.contains("l2.schedule"));
        assertFalse(actionNames.contains("l1.schedule"));
    }

    @Test
    void workQueue_validateHasNoProblems() {
        List<String> problems = WorkQueue.validate();
        assertTrue(problems.isEmpty(), () -> "WorkQueue validation problems: " + problems);
    }
}

