package com.handigital.talenthiring.candidateservice.controller;

import com.handigital.talenthiring.candidateservice.config.SecurityConfig;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.security.AuthenticatedUser;
import com.handigital.talenthiring.candidateservice.security.JwtAuthenticationFilter;
import com.handigital.talenthiring.candidateservice.security.JwtService;
import com.handigital.talenthiring.candidateservice.service.CandidateService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(CandidateRecruiterController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
class CandidateRecruiterSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CandidateService candidateService;

    @MockitoBean
    private JwtService jwtService;

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

    // -------------------------------------------------------------------------
    // CANDIDATES BY RECRUITER (GET /api/v1/candidates/by-recruiter/{recruiter})
    // -------------------------------------------------------------------------
    @Test
    void byRecruiter_unauthenticatedRequest_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/candidates/by-recruiter/recruiter1"))
                .andExpect(status().isUnauthorized());

        verify(candidateService, never()).listByRecruiter(any(), any());
    }

    @Test
    void byRecruiter_authenticatedUserWithView_returns200() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        when(candidateService.listByRecruiter(TENANT_A, "recruiter1"))
                .thenReturn(List.of());

        mockMvc.perform(
                        get("/api/v1/candidates/by-recruiter/recruiter1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                )
                .andExpect(status().isOk());

        verify(candidateService).listByRecruiter(TENANT_A, "recruiter1");
    }

    @Test
    void byRecruiter_tenantMismatch_returns403Forbidden() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        mockMvc.perform(
                        get("/api/v1/candidates/by-recruiter/recruiter1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_B)
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).listByRecruiter(any(), any());
    }

    // -------------------------------------------------------------------------
    // TRANSFER CANDIDATES (POST /api/v1/candidates/transfer)
    // -------------------------------------------------------------------------
    @Test
    void transfer_unauthenticatedRequest_returns401() throws Exception {
        mockMvc.perform(
                        post("/api/v1/candidates/transfer")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"fromRecruiter\":\"recruiter1\",\"toRecruiter\":\"recruiter2\",\"ids\":[1]}")
                )
                .andExpect(status().isUnauthorized());

        verify(candidateService, never()).transfer(any(), any(), any(), any());
    }

    @Test
    void transfer_authenticatedUserWithCandidateEdit_returns200() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.edit")));

        when(candidateService.transfer(eq(TENANT_A), eq("recruiter1"), eq("recruiter2"), any()))
                .thenReturn(Map.of("affected", 1));

        mockMvc.perform(
                        post("/api/v1/candidates/transfer")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"fromRecruiter\":\"recruiter1\",\"toRecruiter\":\"recruiter2\",\"ids\":[1]}")
                )
                .andExpect(status().isOk());

        verify(candidateService).transfer(eq(TENANT_A), eq("recruiter1"), eq("recruiter2"), any());
    }

    @Test
    void transfer_interviewerUser_returns403Forbidden() throws Exception {
        String token = "interviewer-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(4, "interviewer1", "interviewer", TENANT_A, Set.of("candidate.view")));

        mockMvc.perform(
                        post("/api/v1/candidates/transfer")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"fromRecruiter\":\"recruiter1\",\"toRecruiter\":\"recruiter2\",\"ids\":[1]}")
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).transfer(any(), any(), any(), any());
    }

    @Test
    void transfer_tenantMismatch_returns403Forbidden() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.edit")));

        mockMvc.perform(
                        post("/api/v1/candidates/transfer")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_B)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"fromRecruiter\":\"recruiter1\",\"toRecruiter\":\"recruiter2\",\"ids\":[1]}")
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).transfer(any(), any(), any(), any());
    }

    // -------------------------------------------------------------------------
    // BULK CANDIDATES (POST /api/v1/candidates/bulk)
    // -------------------------------------------------------------------------
    @Test
    void bulk_unauthenticatedRequest_returns401() throws Exception {
        mockMvc.perform(
                        post("/api/v1/candidates/bulk")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"action\":\"assign\",\"ids\":[1],\"value\":\"recruiter2\"}")
                )
                .andExpect(status().isUnauthorized());

        verify(candidateService, never()).bulk(any(), any(), any(), any());
    }

    @Test
    void bulk_authenticatedUserWithBulkManage_returns200() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("bulk.manage")));

        when(candidateService.bulk(eq(TENANT_A), eq("assign"), any(), eq("recruiter2")))
                .thenReturn(Map.of("affected", 1));

        mockMvc.perform(
                        post("/api/v1/candidates/bulk")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"action\":\"assign\",\"ids\":[1],\"value\":\"recruiter2\"}")
                )
                .andExpect(status().isOk());

        verify(candidateService).bulk(eq(TENANT_A), eq("assign"), any(), eq("recruiter2"));
    }

    @Test
    void bulk_interviewerUser_returns403Forbidden() throws Exception {
        String token = "interviewer-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(4, "interviewer1", "interviewer", TENANT_A, Set.of("candidate.view")));

        mockMvc.perform(
                        post("/api/v1/candidates/bulk")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"action\":\"assign\",\"ids\":[1],\"value\":\"recruiter2\"}")
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).bulk(any(), any(), any(), any());
    }

    @Test
    void bulk_tenantMismatch_returns403Forbidden() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("bulk.manage")));

        mockMvc.perform(
                        post("/api/v1/candidates/bulk")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_B)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"action\":\"assign\",\"ids\":[1],\"value\":\"recruiter2\"}")
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).bulk(any(), any(), any(), any());
    }
}
