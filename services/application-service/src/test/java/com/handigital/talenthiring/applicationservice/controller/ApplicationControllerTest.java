package com.handigital.talenthiring.applicationservice.controller;

import com.handigital.talenthiring.applicationservice.dto.ApplicationResponse;
import com.handigital.talenthiring.applicationservice.dto.ApplicationTimelineEntryResponse;
import com.handigital.talenthiring.applicationservice.dto.CreateApplicationRequest;
import com.handigital.talenthiring.applicationservice.dto.UpdateApplicationStatusRequest;
import com.handigital.talenthiring.applicationservice.exception.ApplicationNotFoundException;
import com.handigital.talenthiring.applicationservice.exception.DuplicateApplicationException;
import com.handigital.talenthiring.applicationservice.exception.InvalidStatusTransitionException;
import com.handigital.talenthiring.applicationservice.security.JwtService;
import com.handigital.talenthiring.applicationservice.service.ApplicationService;
import com.handigital.talenthiring.applicationservice.service.ApplicationStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ApplicationController.class)
@AutoConfigureMockMvc(addFilters = false)
class ApplicationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JwtService jwtService;

    @MockitoBean
    private ApplicationService applicationService;

    // ============================================================
    // CREATE
    // ============================================================

    @Test
    void createApplication_shouldReturnCreated() throws Exception {

        UUID applicationId =
                UUID.fromString(
                        "762bb9ae-a48d-4eaf-8704-df3ca8435ea4"
                );

        UUID jobId =
                UUID.fromString(
                        "d9e8141a-2a93-4e3e-8a14-2a6c93055260"
                );

        UUID resumeDocId = UUID.fromString("d8b7c9e1-2a93-4e3e-8a14-2a6c93055260");

        ApplicationResponse response =
                new ApplicationResponse();

        response.setId(applicationId);
        response.setCandidateId(1);
        response.setJobId(jobId);
        response.setSource("PORTAL");
        response.setStatus("SCREENING");
        response.setResumeDocumentId(resumeDocId);
        response.setResumePresent(true);

        given(applicationService.create(any(CreateApplicationRequest.class)))
                .willReturn(response);

        String requestBody = """
                {
                    "candidateId": 1,
                    "jobId": "d9e8141a-2a93-4e3e-8a14-2a6c93055260",
                    "source": "PORTAL",
                    "resume": "dGVzdCByZXN1bWU=",
                    "answers": "{\\"experience\\":\\"2 years\\"}",
                    "logistics": "{\\"location\\":\\"Bangalore\\"}"
                }
                """;

        mockMvc.perform(
                        post("/api/v1/applications")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)
                )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status")
                        .value("success"))
                .andExpect(jsonPath("$.message")
                        .doesNotExist())
                .andExpect(jsonPath("$.data.id")
                        .value(applicationId.toString()))
                .andExpect(jsonPath("$.data.candidateId")
                        .value(1))
                .andExpect(jsonPath("$.data.jobId")
                        .value(jobId.toString()))
                .andExpect(jsonPath("$.data.source")
                        .value("PORTAL"))
                .andExpect(jsonPath("$.data.status")
                        .value("SCREENING"))
                .andExpect(jsonPath("$.data.resumeDocumentId")
                        .value(resumeDocId.toString()))
                .andExpect(jsonPath("$.data.resume")
                        .doesNotExist())
                .andExpect(jsonPath("$.data.resumePresent")
                        .value(true));

        verify(applicationService)
                .create(any(CreateApplicationRequest.class));
    }

    @Test
    void createApplication_whenSourceMissing_shouldReturn400()
            throws Exception {

        String requestBody = """
                {
                    "candidateId": 1,
                    "jobId": "d9e8141a-2a93-4e3e-8a14-2a6c93055260"
                }
                """;

        mockMvc.perform(
                        post("/api/v1/applications")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)
                )
                .andExpect(status().isBadRequest());

    }

    @Test
    void createApplication_whenSourceBlank_shouldReturn400()
            throws Exception {

        String requestBody = """
                {
                    "candidateId": 1,
                    "jobId": "d9e8141a-2a93-4e3e-8a14-2a6c93055260",
                    "source": "   "
                }
                """;

        mockMvc.perform(
                        post("/api/v1/applications")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)
                )
                .andExpect(status().isBadRequest());
    }

    @Test
    void createApplication_whenSourceTooLong_shouldReturn400() throws Exception {
        String longSource = "A".repeat(51);

        mockMvc.perform(post("/api/v1/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {
                              "candidateId": 101,
                              "jobId": "11111111-1111-1111-1111-111111111111",
                              "source": "%s"
                            }
                            """.formatted(longSource)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createApplication_whenSourceExactly50Characters_shouldBeAccepted()
            throws Exception {

        String source = "12345678901234567890123456789012345678901234567890";

        ApplicationResponse response =
                new ApplicationResponse();

        response.setId(
                UUID.fromString(
                        "762bb9ae-a48d-4eaf-8704-df3ca8435ea4"
                )
        );
        response.setCandidateId(1);
        response.setJobId(
                UUID.fromString(
                        "d9e8141a-2a93-4e3e-8a14-2a6c93055260"
                )
        );
        response.setSource(source);
        response.setStatus("SCREENING");

        given(applicationService.create(any(CreateApplicationRequest.class)))
                .willReturn(response);

        String requestBody = """
                {
                    "candidateId": 1,
                    "jobId": "d9e8141a-2a93-4e3e-8a14-2a6c93055260",
                    "source": "12345678901234567890123456789012345678901234567890"
                }
                """;

        mockMvc.perform(
                        post("/api/v1/applications")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)
                )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.source")
                        .value(source));

        verify(applicationService)
                .create(any(CreateApplicationRequest.class));
    }

    // ============================================================
    // GET BY ID
    // ============================================================

    @Test
    void getApplicationById_shouldReturnApplication() throws Exception {

        UUID applicationId =
                UUID.fromString(
                        "762bb9ae-a48d-4eaf-8704-df3ca8435ea4"
                );

        UUID jobId =
                UUID.fromString(
                        "d9e8141a-2a93-4e3e-8a14-2a6c93055260"
                );

        ApplicationResponse response =
                new ApplicationResponse();

        response.setId(applicationId);
        response.setCandidateId(1);
        response.setJobId(jobId);
        response.setSource("PORTAL");
        response.setStatus("SCREENING");

        given(applicationService.getById(applicationId))
                .willReturn(response);

        mockMvc.perform(
                        get(
                                "/api/v1/applications/{applicationId}",
                                applicationId
                        )
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status")
                        .value("success"))
                .andExpect(jsonPath("$.data.id")
                        .value(applicationId.toString()))
                .andExpect(jsonPath("$.data.candidateId")
                        .value(1))
                .andExpect(jsonPath("$.data.jobId")
                        .value(jobId.toString()))
                .andExpect(jsonPath("$.data.source")
                        .value("PORTAL"))
                .andExpect(jsonPath("$.data.status")
                        .value("SCREENING"));

        verify(applicationService)
                .getById(applicationId);
    }

    @Test
    void getApplicationById_whenNotFound_shouldReturn404()
            throws Exception {

        UUID applicationId = UUID.randomUUID();

        given(applicationService.getById(applicationId))
                .willThrow(
                        new ApplicationNotFoundException(
                                "Application not found"
                        )
                );

        mockMvc.perform(
                        get(
                                "/api/v1/applications/{applicationId}",
                                applicationId
                        )
                )
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status")
                        .value(404))
                .andExpect(jsonPath("$.message")
                        .value("Application not found"));

        verify(applicationService)
                .getById(applicationId);
    }

    // ============================================================
    // GET ALL
    // ============================================================

    @Test
    void getAllApplications_shouldReturnApplications()
            throws Exception {

        UUID applicationId =
                UUID.fromString(
                        "762bb9ae-a48d-4eaf-8704-df3ca8435ea4"
                );

        UUID jobId =
                UUID.fromString(
                        "d9e8141a-2a93-4e3e-8a14-2a6c93055260"
                );

        ApplicationResponse response =
                new ApplicationResponse();

        response.setId(applicationId);
        response.setCandidateId(1);
        response.setJobId(jobId);
        response.setSource("PORTAL");
        response.setStatus("SCREENING");

        given(applicationService.getAll())
                .willReturn(List.of(response));

        mockMvc.perform(
                        get("/api/v1/applications")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status")
                        .value("success"))
                .andExpect(jsonPath("$.data.length()")
                        .value(1))
                .andExpect(jsonPath("$.data[0].id")
                        .value(applicationId.toString()))
                .andExpect(jsonPath("$.data[0].candidateId")
                        .value(1))
                .andExpect(jsonPath("$.data[0].jobId")
                        .value(jobId.toString()))
                .andExpect(jsonPath("$.data[0].status")
                        .value("SCREENING"));

        verify(applicationService)
                .getAll();
    }

    // ============================================================
    // UPDATE STATUS
    // ============================================================

    @Test
    void updateApplicationStatus_shouldReturnUpdatedApplication()
            throws Exception {

        UUID applicationId =
                UUID.fromString(
                        "762bb9ae-a48d-4eaf-8704-df3ca8435ea4"
                );

        UUID jobId =
                UUID.fromString(
                        "d9e8141a-2a93-4e3e-8a14-2a6c93055260"
                );

        ApplicationResponse response =
                new ApplicationResponse();

        response.setId(applicationId);
        response.setCandidateId(1);
        response.setJobId(jobId);
        response.setSource("PORTAL");
        response.setStatus("SCREENING_SELECTED");

        given(
                applicationService.updateStatus(
                        eq(applicationId),
                        eq(ApplicationStatus.SCREENING_SELECTED),
                        eq(null)
                )
        ).willReturn(response);

        String requestBody = """
                {
                    "status": "SCREENING_SELECTED"
                }
                """;

        mockMvc.perform(
                        patch(
                                "/api/v1/applications/{applicationId}/status",
                                applicationId
                        )
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status")
                        .value("success"))
                .andExpect(jsonPath("$.data.id")
                        .value(applicationId.toString()))
                .andExpect(jsonPath("$.data.status")
                        .value("SCREENING_SELECTED"));

        verify(applicationService)
                .updateStatus(
                        applicationId,
                        ApplicationStatus.SCREENING_SELECTED,
                        null
                );
    }

    @Test
    void updateApplicationStatus_whenInvalidTransition_shouldReturn400()
            throws Exception {

        UUID applicationId = UUID.randomUUID();

        given(
                applicationService.updateStatus(
                        eq(applicationId),
                        eq(ApplicationStatus.L1_SCHEDULE),
                        eq(null)
                )
        ).willThrow(
                new InvalidStatusTransitionException(
                        "Invalid application status transition: " +
                                "SCREENING -> L1_SCHEDULE"
                )
        );

        String requestBody = """
                {
                    "status": "L1_SCHEDULE"
                }
                """;

        mockMvc.perform(
                        patch(
                                "/api/v1/applications/{applicationId}/status",
                                applicationId
                        )
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status")
                        .value(400))
                .andExpect(
                        jsonPath("$.message")
                                .value(
                                        "Invalid application status transition: " +
                                                "SCREENING -> L1_SCHEDULE"
                                )
                );

        verify(applicationService)
                .updateStatus(
                        applicationId,
                        ApplicationStatus.L1_SCHEDULE,
                        null
                );
    }

    @Test
    void updateApplicationStatus_whenApplicationNotFound_shouldReturn404()
            throws Exception {

        UUID applicationId = UUID.randomUUID();

        given(
                applicationService.updateStatus(
                        eq(applicationId),
                        eq(ApplicationStatus.SCREENING_SELECTED),
                        eq(null)
                )
        ).willThrow(
                new ApplicationNotFoundException(
                        "Application not found"
                )
        );

        String requestBody = """
                {
                    "status": "SCREENING_SELECTED"
                }
                """;

        mockMvc.perform(
                        patch(
                                "/api/v1/applications/{applicationId}/status",
                                applicationId
                        )
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)
                )
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status")
                        .value(404))
                .andExpect(
                        jsonPath("$.message")
                                .value("Application not found")
                );

        verify(applicationService)
                .updateStatus(
                        applicationId,
                        ApplicationStatus.SCREENING_SELECTED,
                        null
                );
    }

    // ============================================================
    // DUPLICATE
    // ============================================================

    @Test
    void createApplication_whenDuplicate_shouldReturn400()
            throws Exception {

        given(
                applicationService.create(
                        any(CreateApplicationRequest.class)
                )
        ).willThrow(
                new DuplicateApplicationException(
                        "Candidate has already applied to this job"
                )
        );

        String requestBody = """
                {
                    "candidateId": 1,
                    "jobId": "d9e8141a-2a93-4e3e-8a14-2a6c93055260",
                    "source": "PORTAL"
                }
                """;

        mockMvc.perform(
                        post("/api/v1/applications")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status")
                        .value(400))
                .andExpect(
                        jsonPath("$.message")
                                .value(
                                        "Candidate has already applied to this job"
                                )
                );

        verify(applicationService)
                .create(any(CreateApplicationRequest.class));
    }

    // ============================================================
    // TIMELINE
    // ============================================================

    @Test
    void getTimeline_shouldReturnOrderedEntriesWithAllFields() throws Exception {

        UUID applicationId =
                UUID.fromString(
                        "762bb9ae-a48d-4eaf-8704-df3ca8435ea4"
                );

        ApplicationTimelineEntryResponse first =
                new ApplicationTimelineEntryResponse(
                        UUID.fromString("11111111-1111-1111-1111-111111111111"),
                        applicationId,
                        null,
                        "SCREENING",
                        null,
                        null,
                        null,
                        null,
                        null,
                        OffsetDateTime.parse("2024-01-01T10:00:00Z")
                );

        ApplicationTimelineEntryResponse second =
                new ApplicationTimelineEntryResponse(
                        UUID.fromString("22222222-2222-2222-2222-222222222222"),
                        applicationId,
                        "SCREENING",
                        "SCREENING_SELECTED",
                        "screening.select",
                        "Strong technical fit",
                        100,
                        "RECRUITER",
                        "corr-1",
                        OffsetDateTime.parse("2024-01-02T10:00:00Z")
                );

        given(applicationService.getTimeline(applicationId))
                .willReturn(List.of(first, second));

        mockMvc.perform(
                        get(
                                "/api/v1/applications/{applicationId}/timeline",
                                applicationId
                        )
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].applicationId").value(applicationId.toString()))
                .andExpect(jsonPath("$.data[0].fromStatus").doesNotExist())
                .andExpect(jsonPath("$.data[0].toStatus").value("SCREENING"))
                .andExpect(jsonPath("$.data[1].fromStatus").value("SCREENING"))
                .andExpect(jsonPath("$.data[1].toStatus").value("SCREENING_SELECTED"))
                .andExpect(jsonPath("$.data[1].action").value("screening.select"))
                .andExpect(jsonPath("$.data[1].reason").value("Strong technical fit"))
                .andExpect(jsonPath("$.data[1].actorUserId").value(100))
                .andExpect(jsonPath("$.data[1].actorRole").value("RECRUITER"))
                .andExpect(jsonPath("$.data[1].correlationId").value("corr-1"));

        verify(applicationService)
                .getTimeline(applicationId);
    }

    @Test
    void getTimeline_whenApplicationNotFound_shouldReturn404() throws Exception {

        UUID applicationId = UUID.randomUUID();

        given(applicationService.getTimeline(applicationId))
                .willThrow(
                        new ApplicationNotFoundException(
                                "Application not found"
                        )
                );

        mockMvc.perform(
                        get(
                                "/api/v1/applications/{applicationId}/timeline",
                                applicationId
                        )
                )
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Application not found"));

        verify(applicationService)
                .getTimeline(applicationId);
    }

    @Test
    void getTimeline_whenNoHistory_shouldReturn200WithEmptyArray() throws Exception {

        UUID applicationId = UUID.randomUUID();

        given(applicationService.getTimeline(applicationId))
                .willReturn(List.of());

        mockMvc.perform(
                        get(
                                "/api/v1/applications/{applicationId}/timeline",
                                applicationId
                        )
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.length()").value(0));

        verify(applicationService)
                .getTimeline(applicationId);
    }

    // ============================================================
    // BULK STATUS
    // ============================================================

    @Test
    void bulkStatus_shouldReturnAffectedAndSkippedInEnvelope() throws Exception {

        UUID movedId = UUID.randomUUID();
        UUID skippedId = UUID.randomUUID();

        java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("affected", 1);
        result.put("unchanged", 0);
        result.put("skipped", List.of(java.util.Map.of(
                "id", skippedId,
                "reason", "Invalid application status transition: L1_FEEDBACK -> SCREENING_SELECTED"
        )));

        given(applicationService.bulkUpdateStatus(List.of(movedId, skippedId), "SCREENING_SELECTED"))
                .willReturn(result);

        String requestBody = """
                {
                    "applicationIds": ["%s", "%s"],
                    "status": "SCREENING_SELECTED"
                }
                """.formatted(movedId, skippedId);

        mockMvc.perform(
                        post("/api/v1/applications/bulk-status")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.message").value("1 application(s) updated"))
                .andExpect(jsonPath("$.data.affected").value(1))
                .andExpect(jsonPath("$.data.skipped[0].id").value(skippedId.toString()))
                .andExpect(jsonPath("$.data.skipped[0].reason").exists());
    }

    @Test
    void bulkStatus_withEmptySelection_shouldReturn400() throws Exception {

        mockMvc.perform(
                        post("/api/v1/applications/bulk-status")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {
                                            "applicationIds": [],
                                            "status": "SCREENING_SELECTED"
                                        }
                                        """)
                )
                .andExpect(status().isBadRequest());
    }

    @Test
    void bulkStatus_withoutStatus_shouldReturn400() throws Exception {

        mockMvc.perform(
                        post("/api/v1/applications/bulk-status")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {
                                            "applicationIds": ["762bb9ae-a48d-4eaf-8704-df3ca8435ea4"]
                                        }
                                        """)
                )
                .andExpect(status().isBadRequest());
    }

    @Test
    void bulkStatus_withUnknownStatus_shouldReturn400() throws Exception {

        given(applicationService.bulkUpdateStatus(any(), eq("L1-SELECTED")))
                .willThrow(new InvalidStatusTransitionException(
                        "Unknown application status: L1-SELECTED"
                ));

        mockMvc.perform(
                        post("/api/v1/applications/bulk-status")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {
                                            "applicationIds": ["762bb9ae-a48d-4eaf-8704-df3ca8435ea4"],
                                            "status": "L1-SELECTED"
                                        }
                                        """)
                )
                .andExpect(status().isBadRequest());
    }
}