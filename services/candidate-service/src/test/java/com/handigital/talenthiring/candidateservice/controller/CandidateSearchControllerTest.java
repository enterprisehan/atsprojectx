package com.handigital.talenthiring.candidateservice.controller;

import com.handigital.talenthiring.candidateservice.dto.export.ExportResult;
import com.handigital.talenthiring.candidateservice.dto.search.CandidateSearchCriteria;
import com.handigital.talenthiring.candidateservice.dto.search.CandidateSearchCriteriaParser;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.security.AuthenticatedUser;
import com.handigital.talenthiring.candidateservice.security.JwtService;
import com.handigital.talenthiring.candidateservice.service.CandidateExportService;
import com.handigital.talenthiring.candidateservice.service.CandidateService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(CandidateSearchController.class)
@Import(CandidateSearchCriteriaParser.class)
@AutoConfigureMockMvc(addFilters = false)
@org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
class CandidateSearchControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CandidateService candidateService;

    @MockitoBean
    private CandidateExportService candidateExportService;

    @MockitoBean
    private JwtService jwtService;

    private static final String TENANT_ID = "tenant-a";

    @BeforeEach
    void setUp() {
        AuthenticatedUser user = new AuthenticatedUser(
                1,
                "recruiter1",
                "recruiter",
                TENANT_ID,
                Set.of("candidate.view", "candidate.create", "candidate.edit", "candidate.delete", "bulk.manage")
        );

        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(
                        user,
                        null,
                        List.of(
                                new SimpleGrantedAuthority("candidate.view"),
                                new SimpleGrantedAuthority("candidate.create"),
                                new SimpleGrantedAuthority("candidate.edit"),
                                new SimpleGrantedAuthority("candidate.delete"),
                                new SimpleGrantedAuthority("bulk.manage")
                        )
                );

        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @Test
    void list_shouldReturnPagedCandidates() throws Exception {
        Candidate candidate = new Candidate();
        candidate.setId(1);
        candidate.setName("Alice");
        candidate.setEmail("alice@example.com");

        when(candidateService.listAll(eq(TENANT_ID), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(candidate), PageRequest.of(0, 20), 1));

        mockMvc.perform(
                        get("/api/v1/candidates")
                                .header("X-Tenant-ID", TENANT_ID)
                )
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Alice")));
    }

    @Test
    void search_shouldReturnFilteredCandidates() throws Exception {
        Candidate candidate = new Candidate();
        candidate.setId(2);
        candidate.setName("Bob");
        candidate.setEmail("bob@example.com");

        when(candidateService.search(
                eq(TENANT_ID), eq("Bob"), isNull(), isNull(), isNull(), isNull(), isNull(), eq(false), any(Pageable.class)
        )).thenReturn(new PageImpl<>(List.of(candidate), PageRequest.of(0, 20), 1));

        mockMvc.perform(
                        get("/api/v1/candidates/search")
                                .header("X-Tenant-ID", TENANT_ID)
                                .param("q", "Bob")
                )
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Bob")));
    }

    @Test
    void export_shouldReturnCsvWithProperHeadersAndData() throws Exception {
        String csvContent = "ID,Name,Email,Mobile,Experience (yrs),Client,Position,Recruiter,Date Created\r\n" +
                "1,John Doe,john@example.com,9876543210,5,ABC,Developer,recruiter1,2026-09-18\r\n";

        when(candidateExportService.exportCsv(eq(TENANT_ID), any(CandidateSearchCriteria.class)))
                .thenReturn(new ExportResult(csvContent.getBytes(StandardCharsets.UTF_8), 1, List.of()));

        mockMvc.perform(
                        get("/api/v1/candidates/export")
                                .header("X-Tenant-ID", TENANT_ID)
                                .param("q", "John")
                )
                .andExpect(status().isOk())
                .andExpect(header().string(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"candidates.csv\""
                ))
                .andExpect(header().string(
                        "X-Total-Rows",
                        "1"
                ))
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andExpect(content().string(containsString("John Doe,john@example.com,9876543210")));
    }

    @Test
    void export_shouldReturnMissingIdsHeaderWhenReported() throws Exception {
        String csvContent = "ID,Name,Email,Mobile,Experience (yrs),Client,Position,Recruiter,Date Created\r\n";

        when(candidateExportService.exportCsv(eq(TENANT_ID), any(CandidateSearchCriteria.class)))
                .thenReturn(new ExportResult(csvContent.getBytes(StandardCharsets.UTF_8), 0, List.of(99, 100)));

        mockMvc.perform(
                        get("/api/v1/candidates/export")
                                .header("X-Tenant-ID", TENANT_ID)
                                .param("ids", "99,100")
                )
                .andExpect(status().isOk())
                .andExpect(header().string("X-Missing-Ids", "99,100"));
    }
}
