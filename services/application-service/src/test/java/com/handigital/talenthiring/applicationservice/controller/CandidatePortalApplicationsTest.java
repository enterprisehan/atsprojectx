package com.handigital.talenthiring.applicationservice.controller;

import com.handigital.talenthiring.applicationservice.dto.CandidatePortalApplicationResponse;
import com.handigital.talenthiring.applicationservice.exception.ApplicationNotFoundException;
import com.handigital.talenthiring.applicationservice.security.JwtService;
import com.handigital.talenthiring.applicationservice.service.ApplicationService;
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

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ApplicationController.class)
@AutoConfigureMockMvc(addFilters = false)
class CandidatePortalApplicationsTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JwtService jwtService;

    @MockitoBean
    private ApplicationService applicationService;

    @Test
    void getMyApplications_returnsCandidateApplicationsWithProjectedStatusAndLabel() throws Exception {
        UUID appId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();

        // Constructor automatically projects internal status to safe candidate status & label
        CandidatePortalApplicationResponse response = new CandidatePortalApplicationResponse(
                appId,
                101,
                "Rahul Sharma",
                jobId,
                "Senior Java Engineer",
                "SCREENING_SELECTED",
                OffsetDateTime.now(),
                OffsetDateTime.now()
        );

        given(applicationService.getMyApplications()).willReturn(List.of(response));

        mockMvc.perform(get("/api/v1/applications/my-applications")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data[0].id").value(appId.toString()))
                .andExpect(jsonPath("$.data[0].jobTitle").value("Senior Java Engineer"))
                .andExpect(jsonPath("$.data[0].status").value("SHORTLISTED"))
                .andExpect(jsonPath("$.data[0].statusLabel").value("Shortlisted"))
                // Ensure internal workflow / evaluation fields are NOT exposed
                .andExpect(jsonPath("$.data[0].rejectionReason").doesNotExist())
                .andExpect(jsonPath("$.data[0].answers").doesNotExist())
                .andExpect(jsonPath("$.data[0].aiScreeningResult").doesNotExist())
                .andExpect(jsonPath("$.data[0].recruiterNotes").doesNotExist());
    }

    @Test
    void getMyApplication_returnsSingleApplicationWithProjectedStatusAndLabel() throws Exception {
        UUID appId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();

        CandidatePortalApplicationResponse response = new CandidatePortalApplicationResponse(
                appId,
                101,
                "Rahul Sharma",
                jobId,
                "Senior Java Engineer",
                "SELECTED",
                OffsetDateTime.now(),
                OffsetDateTime.now()
        );

        given(applicationService.getMyApplication(appId)).willReturn(response);

        mockMvc.perform(get("/api/v1/applications/my-applications/{applicationId}", appId)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.id").value(appId.toString()))
                .andExpect(jsonPath("$.data.status").value("SELECTED"))
                .andExpect(jsonPath("$.data.statusLabel").value("Selected"))
                .andExpect(jsonPath("$.data.rejectionReason").doesNotExist())
                .andExpect(jsonPath("$.data.answers").doesNotExist())
                .andExpect(jsonPath("$.data.aiScreeningResult").doesNotExist());
    }

    @Test
    void getMyApplication_notFound_returns404() throws Exception {
        UUID appId = UUID.randomUUID();

        given(applicationService.getMyApplication(appId))
                .willThrow(new ApplicationNotFoundException("Application not found with id: " + appId));

        mockMvc.perform(get("/api/v1/applications/my-applications/{applicationId}", appId)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound());
    }
}
