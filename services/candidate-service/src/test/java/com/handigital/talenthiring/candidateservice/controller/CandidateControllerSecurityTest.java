package com.handigital.talenthiring.candidateservice.controller;

import com.handigital.talenthiring.candidateservice.config.SecurityConfig;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.exception.CandidateNotFoundException;
import com.handigital.talenthiring.candidateservice.security.AuthenticatedUser;
import com.handigital.talenthiring.candidateservice.security.JwtAuthenticationFilter;
import com.handigital.talenthiring.candidateservice.security.JwtService;
import com.handigital.talenthiring.candidateservice.service.CandidateService;
import com.handigital.talenthiring.candidateservice.mapper.CandidateDtoMapper;
import io.jsonwebtoken.security.SecurityException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.http.MediaType;

@WebMvcTest(CandidateController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, CandidateDtoMapper.class,
        com.handigital.talenthiring.candidateservice.security.CurrentRequestTokenResolver.class})
class CandidateControllerSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CandidateService candidateService;

    @MockitoBean
    private com.handigital.talenthiring.candidateservice.service.CandidateResumeMigrationService resumeMigrationService;

    @MockitoBean
    private JwtService jwtService;

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

    // -------------------------------------------------------------------------
    // TEST 1 — UNAUTHENTICATED DELETE
    // -------------------------------------------------------------------------
    @Test
    void delete_unauthenticatedRequest_returns401() throws Exception {
        mockMvc.perform(
                        delete("/api/v1/candidates/1")
                )
                .andExpect(status().isUnauthorized());

        verify(candidateService, never()).delete(any(), any(), any(), any());
    }

    // -------------------------------------------------------------------------
    // TEST 2 — MANAGEMENT USER WITH CANDIDATE.DELETE
    // -------------------------------------------------------------------------
    @Test
    void delete_managementUserWithPermission_returns204AndCallsService() throws Exception {
        String token = "valid-mgmt-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(1, "manager1", "management", TENANT_A, Set.of("candidate.delete")));

        doNothing().when(candidateService).delete(eq(1), eq(TENANT_A), eq("manager1"), any());

        mockMvc.perform(
                        delete("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                )
                .andExpect(status().isNoContent());

        verify(candidateService).delete(eq(1), eq(TENANT_A), eq("manager1"), any());
    }

    // -------------------------------------------------------------------------
    // TEST 3 — RECRUITER DELETE
    // -------------------------------------------------------------------------
    @Test
    void delete_recruiterUser_returns403Forbidden() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        mockMvc.perform(
                        delete("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).delete(any(), any(), any(), any());
    }

    // -------------------------------------------------------------------------
    // TEST 4 — HIRING MANAGER DELETE
    // -------------------------------------------------------------------------
    @Test
    void delete_hiringManagerUser_returns403Forbidden() throws Exception {
        String token = "hm-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(3, "hm1", "hiring_manager", TENANT_A, Set.of("candidate.view", "candidate.move")));

        mockMvc.perform(
                        delete("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).delete(any(), any(), any(), any());
    }

    // -------------------------------------------------------------------------
    // TEST 5 — INTERVIEWER DELETE
    // -------------------------------------------------------------------------
    @Test
    void delete_interviewerUser_returns403Forbidden() throws Exception {
        String token = "interviewer-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(4, "interviewer1", "interviewer", TENANT_A, Set.of("candidate.view")));

        mockMvc.perform(
                        delete("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).delete(any(), any(), any(), any());
    }

    // -------------------------------------------------------------------------
    // TEST 6 — TENANT MISMATCH
    // -------------------------------------------------------------------------
    @Test
    void delete_tenantMismatchBetweenHeaderAndJwt_returns403Forbidden() throws Exception {
        String token = "valid-mgmt-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(1, "manager1", "management", TENANT_A, Set.of("candidate.delete")));

        mockMvc.perform(
                        delete("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_B)
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).delete(any(), any(), any(), any());
    }

    // -------------------------------------------------------------------------
    // TEST 7 — MISSING X-TENANT-ID (FALLS BACK TO JWT TENANT)
    // -------------------------------------------------------------------------
    @Test
    void delete_missingXTenantIdHeader_usesJwtTenantAndProceeds() throws Exception {
        String token = "valid-mgmt-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(1, "manager1", "management", TENANT_A, Set.of("candidate.delete")));

        doNothing().when(candidateService).delete(eq(1), eq(TENANT_A), eq("manager1"), any());

        mockMvc.perform(
                        delete("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                )
                .andExpect(status().isNoContent());

        verify(candidateService).delete(eq(1), eq(TENANT_A), eq("manager1"), any());
    }

    // -------------------------------------------------------------------------
    // TEST 8 — ACTOR IDENTITY CANNOT BE SPOOFED
    // -------------------------------------------------------------------------
    @Test
    void delete_actorIdentityFromJwtPrincipal_ignoresClientSuppliedHeadersAndParams() throws Exception {
        String token = "valid-mgmt-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(1, "manager1", "management", TENANT_A, Set.of("candidate.delete")));

        doNothing().when(candidateService).delete(eq(1), eq(TENANT_A), eq("manager1"), any());

        mockMvc.perform(
                        delete("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                                .header("X-Actor", "attacker")
                                .header("X-Username", "attacker")
                                .param("username", "attacker")
                )
                .andExpect(status().isNoContent());

        // Verifies that actor passed to service is strictly the authenticated JWT username "manager1"
        verify(candidateService).delete(eq(1), eq(TENANT_A), eq("manager1"), any());
    }

    // -------------------------------------------------------------------------
    // TEST 9 — MISSING CANDIDATE / CROSS-TENANT CANDIDATE
    // -------------------------------------------------------------------------
    @Test
    void delete_candidateNotFoundOrBelongsToAnotherTenant_returns404NotFound() throws Exception {
        String token = "valid-mgmt-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(1, "manager1", "management", TENANT_A, Set.of("candidate.delete")));

        doThrow(new CandidateNotFoundException("Candidate not found: 999"))
                .when(candidateService).delete(eq(999), eq(TENANT_A), eq("manager1"), any());

        mockMvc.perform(
                        delete("/api/v1/candidates/999")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                )
                .andExpect(status().isNotFound());

        verify(candidateService).delete(eq(999), eq(TENANT_A), eq("manager1"), any());
    }

    // -------------------------------------------------------------------------
    // TEST 10 — INVALID OR EXPIRED JWT
    // -------------------------------------------------------------------------
    @Test
    void delete_invalidOrExpiredJwt_returns401Unauthorized() throws Exception {
        String token = "bad-token";
        when(jwtService.validateAndExtractUser(token))
                .thenThrow(new SecurityException("Invalid JWT signature"));

        mockMvc.perform(
                        delete("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                )
                .andExpect(status().isUnauthorized());

        verify(candidateService, never()).delete(any(), any(), any(), any());
    }

    // -------------------------------------------------------------------------
    // CREATE CANDIDATE (POST /api/v1/candidates)
    // -------------------------------------------------------------------------
    @Test
    void create_unauthenticatedRequest_returns401() throws Exception {
        mockMvc.perform(
                        post("/api/v1/candidates")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Test\",\"email\":\"test@example.com\",\"mobile\":\"9999999999\",\"client\":\"Client\"}")
                )
                .andExpect(status().isUnauthorized());

        verify(candidateService, never()).create(any(), any(), any());
    }

    @Test
    void create_recruiterUser_returns201AndCallsService() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.create")));

        Candidate saved = new Candidate();
        saved.setId(10);
        saved.setTenantId(TENANT_A);
        saved.setName("Test");
        saved.setEmail("test@example.com");
        when(candidateService.create(any(), any(), any())).thenReturn(saved);

        mockMvc.perform(
                        post("/api/v1/candidates")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Test\",\"email\":\"test@example.com\",\"mobile\":\"9999999999\",\"client\":\"Client\"}")
                )
                .andExpect(status().isCreated());

        verify(candidateService).create(any(), any(), any());
    }

    @Test
    void create_interviewerUser_returns403Forbidden() throws Exception {
        String token = "interviewer-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(4, "interviewer1", "interviewer", TENANT_A, Set.of("candidate.view")));

        mockMvc.perform(
                        post("/api/v1/candidates")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Test\",\"email\":\"test@example.com\",\"mobile\":\"9999999999\",\"client\":\"Client\"}")
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).create(any(), any(), any());
    }

    @Test
    void create_tenantMismatch_returns403Forbidden() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.create")));

        mockMvc.perform(
                        post("/api/v1/candidates")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_B)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Test\",\"email\":\"test@example.com\",\"mobile\":\"9999999999\",\"client\":\"Client\"}")
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).create(any(), any(), any());
    }

    // -------------------------------------------------------------------------
    // GET CANDIDATE BY ID (GET /api/v1/candidates/{id})
    // -------------------------------------------------------------------------
    @Test
    void getById_unauthenticatedRequest_returns401() throws Exception {
        mockMvc.perform(
                        get("/api/v1/candidates/1")
                )
                .andExpect(status().isUnauthorized());

        verify(candidateService, never()).getById(any(), any());
    }

    @Test
    void getById_authenticatedUserWithView_returns200() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        Candidate candidate = new Candidate();
        candidate.setId(1);
        candidate.setTenantId(TENANT_A);
        candidate.setName("Test");
        candidate.setEmail("test@example.com");
        when(candidateService.getById(1, TENANT_A)).thenReturn(candidate);

        mockMvc.perform(
                        get("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                )
                .andExpect(status().isOk());

        verify(candidateService).getById(1, TENANT_A);
    }

    @Test
    void getById_tenantMismatch_returns403Forbidden() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        mockMvc.perform(
                        get("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_B)
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).getById(any(), any());
    }

    @Test
    void getById_crossTenantOrNotFound_returns404() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        when(candidateService.getById(999, TENANT_A))
                .thenThrow(new CandidateNotFoundException("Candidate not found: 999"));

        mockMvc.perform(
                        get("/api/v1/candidates/999")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                )
                .andExpect(status().isNotFound());

        verify(candidateService).getById(999, TENANT_A);
    }

    // -------------------------------------------------------------------------
    // UPDATE CANDIDATE (PUT /api/v1/candidates/{id})
    // -------------------------------------------------------------------------
    @Test
    void update_unauthenticatedRequest_returns401() throws Exception {
        mockMvc.perform(
                        put("/api/v1/candidates/1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Updated\"}")
                )
                .andExpect(status().isUnauthorized());

        verify(candidateService, never()).update(any(), any(), any(), any());
    }

    @Test
    void update_recruiterUser_returns200AndCallsService() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.edit")));

        Candidate existing = new Candidate();
        existing.setId(1);
        existing.setTenantId(TENANT_A);
        existing.setName("Existing");
        existing.setEmail("test@example.com");

        when(candidateService.getById(1, TENANT_A)).thenReturn(existing);
        when(candidateService.update(any(), eq(TENANT_A), any(), any())).thenReturn(existing);

        mockMvc.perform(
                        put("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Updated\"}")
                )
                .andExpect(status().isOk());

        verify(candidateService).update(any(), eq(TENANT_A), any(), any());
    }

    @Test
    void update_interviewerUser_returns403Forbidden() throws Exception {
        String token = "interviewer-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(4, "interviewer1", "interviewer", TENANT_A, Set.of("candidate.view")));

        mockMvc.perform(
                        put("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Updated\"}")
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).update(any(), any(), any(), any());
    }

    @Test
    void update_tenantMismatch_returns403Forbidden() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.edit")));

        mockMvc.perform(
                        put("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_B)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Updated\"}")
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).update(any(), any(), any(), any());
    }

    @Test
    void update_crossTenantOrNotFound_returns404() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.edit")));

        when(candidateService.getById(999, TENANT_A))
                .thenThrow(new CandidateNotFoundException("Candidate not found: 999"));

        mockMvc.perform(
                        put("/api/v1/candidates/999")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Updated\"}")
                )
                .andExpect(status().isNotFound());

        verify(candidateService, never()).update(any(), any(), any(), any());
    }

    // -------------------------------------------------------------------------
    // DOWNLOAD RESUME (GET /api/v1/candidates/{id}/resume)
    // -------------------------------------------------------------------------
    @Test
    void downloadResume_unauthenticatedRequest_returns401() throws Exception {
        mockMvc.perform(
                        get("/api/v1/candidates/1/resume")
                )
                .andExpect(status().isUnauthorized());

        verify(candidateService, never()).getResume(any(), any(), any());
    }

    @Test
    void downloadResume_authenticatedUser_returns200() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        CandidateService.ResumeDownloadData resumeData = new CandidateService.ResumeDownloadData(
                "dummy-resume".getBytes(),
                "Alice_resume",
                "application/pdf",
                "pdf"
        );
        when(candidateService.getResume(eq(1), eq(TENANT_A), any())).thenReturn(resumeData);

        mockMvc.perform(
                        get("/api/v1/candidates/1/resume")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                )
                .andExpect(status().isOk());

        verify(candidateService).getResume(eq(1), eq(TENANT_A), any());
    }

    @Test
    void downloadResume_tenantMismatch_returns403Forbidden() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        mockMvc.perform(
                        get("/api/v1/candidates/1/resume")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_B)
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).getResume(any(), any(), any());
    }

    @Test
    void downloadResume_crossTenantOrNotFound_returns404() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        when(candidateService.getResume(eq(999), eq(TENANT_A), any()))
                .thenThrow(new CandidateNotFoundException("Candidate not found: 999"));

        mockMvc.perform(
                        get("/api/v1/candidates/999/resume")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                )
                .andExpect(status().isNotFound());

        verify(candidateService).getResume(eq(999), eq(TENANT_A), any());
    }
}
