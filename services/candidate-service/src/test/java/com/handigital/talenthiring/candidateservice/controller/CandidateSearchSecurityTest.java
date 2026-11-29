package com.handigital.talenthiring.candidateservice.controller;

import com.handigital.talenthiring.candidateservice.config.SecurityConfig;
import com.handigital.talenthiring.candidateservice.dto.export.ExportResult;
import com.handigital.talenthiring.candidateservice.dto.search.CandidateSearchCriteriaParser;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.security.AuthenticatedUser;
import com.handigital.talenthiring.candidateservice.security.JwtAuthenticationFilter;
import com.handigital.talenthiring.candidateservice.security.JwtService;
import com.handigital.talenthiring.candidateservice.service.CandidateExportService;
import com.handigital.talenthiring.candidateservice.service.CandidateService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(CandidateSearchController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, CandidateSearchCriteriaParser.class})
class CandidateSearchSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CandidateService candidateService;

    @MockitoBean
    private CandidateExportService candidateExportService;

    @MockitoBean
    private JwtService jwtService;

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

    // -------------------------------------------------------------------------
    // LIST CANDIDATES (GET /api/v1/candidates)
    // -------------------------------------------------------------------------
    @Test
    void list_unauthenticatedRequest_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/candidates"))
                .andExpect(status().isUnauthorized());

        verify(candidateService, never()).listAll(any(), any());
    }

    @Test
    void list_authenticatedUserWithView_returns200() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        when(candidateService.listAll(eq(TENANT_A), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        mockMvc.perform(
                        get("/api/v1/candidates")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                )
                .andExpect(status().isOk());

        verify(candidateService).listAll(eq(TENANT_A), any(Pageable.class));
    }

    @Test
    void list_tenantMismatch_returns403Forbidden() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        mockMvc.perform(
                        get("/api/v1/candidates")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_B)
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).listAll(any(), any());
    }

    // -------------------------------------------------------------------------
    // SEARCH CANDIDATES (GET /api/v1/candidates/search)
    // -------------------------------------------------------------------------
    @Test
    void search_unauthenticatedRequest_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/candidates/search"))
                .andExpect(status().isUnauthorized());

        verify(candidateService, never()).search(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    }

    @Test
    void search_authenticatedUserWithView_returns200() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        when(candidateService.search(eq(TENANT_A), any(), any(), any(), any(), any(), any(), anyBoolean(), any()))
                .thenReturn(new PageImpl<>(List.of()));

        mockMvc.perform(
                        get("/api/v1/candidates/search")
                                .param("q", "Java")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                )
                .andExpect(status().isOk());

        verify(candidateService).search(eq(TENANT_A), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    }

    @Test
    void search_tenantMismatch_returns403Forbidden() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        mockMvc.perform(
                        get("/api/v1/candidates/search")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_B)
                )
                .andExpect(status().isForbidden());

        verify(candidateService, never()).search(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    }

    // -------------------------------------------------------------------------
    // EXPORT CANDIDATES (GET /api/v1/candidates/export)
    // -------------------------------------------------------------------------
    @Test
    void export_unauthenticatedRequest_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/candidates/export"))
                .andExpect(status().isUnauthorized());

        verify(candidateExportService, never()).exportCsv(any(), any());
    }

    @Test
    void export_authenticatedUserWithView_returns200() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        ExportResult exportResult = new ExportResult("ID,Name\n1,Alice\n".getBytes(StandardCharsets.UTF_8), 1, List.of());
        when(candidateExportService.exportCsv(eq(TENANT_A), any()))
                .thenReturn(exportResult);

        mockMvc.perform(
                        get("/api/v1/candidates/export")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                )
                .andExpect(status().isOk());

        verify(candidateExportService).exportCsv(eq(TENANT_A), any());
    }

    @Test
    void export_tenantMismatch_returns403Forbidden() throws Exception {
        String token = "recruiter-token";
        when(jwtService.validateAndExtractUser(token))
                .thenReturn(new AuthenticatedUser(2, "recruiter1", "recruiter", TENANT_A, Set.of("candidate.view")));

        mockMvc.perform(
                        get("/api/v1/candidates/export")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_B)
                )
                .andExpect(status().isForbidden());

        verify(candidateExportService, never()).exportCsv(any(), any());
    }
}
