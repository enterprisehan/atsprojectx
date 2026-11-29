package com.handigital.talenthiring.candidateservice.controller;

import com.handigital.talenthiring.candidateservice.dto.request.BulkCandidateRequest;
import com.handigital.talenthiring.candidateservice.dto.request.CandidateCreateRequest;
import com.handigital.talenthiring.candidateservice.dto.request.CandidateTransferRequest;
import com.handigital.talenthiring.candidateservice.dto.request.CandidateUpdateRequest;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.exception.InvalidRecruiterTransferException;
import com.handigital.talenthiring.candidateservice.exception.NoCandidatesToTransferException;
import com.handigital.talenthiring.candidateservice.exception.ResumeNotFoundException;
import com.handigital.talenthiring.candidateservice.security.AuthenticatedUser;
import com.handigital.talenthiring.candidateservice.security.JwtService;
import com.handigital.talenthiring.candidateservice.service.CandidateService;
import org.junit.jupiter.api.AfterEach;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.handigital.talenthiring.candidateservice.dto.export.ExportResult;
import com.handigital.talenthiring.candidateservice.mapper.CandidateDtoMapper;
import com.handigital.talenthiring.candidateservice.dto.search.CandidateSearchCriteriaParser;
import com.handigital.talenthiring.candidateservice.service.CandidateExportService;
import org.springframework.context.annotation.Import;

import java.nio.charset.StandardCharsets;

@WebMvcTest({CandidateController.class, CandidateSearchController.class, CandidateRecruiterController.class})
@Import({CandidateDtoMapper.class, CandidateSearchCriteriaParser.class, com.handigital.talenthiring.candidateservice.security.CurrentRequestTokenResolver.class})
@AutoConfigureMockMvc(addFilters = false)
@org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
class CandidateControllerTest {

    @Autowired
    private MockMvc mockMvc;

    private final JsonMapper objectMapper = new JsonMapper();

    @MockitoBean
    private CandidateService candidateService;

    @MockitoBean
    private com.handigital.talenthiring.candidateservice.service.CandidateResumeMigrationService resumeMigrationService;

    @MockitoBean
    private CandidateExportService candidateExportService;

    @MockitoBean
    private JwtService jwtService;

    private static final String TENANT_ID = "tenant-a";

    private Candidate candidate;

    @BeforeEach
    void setUp() {
        setDefaultAuthenticatedUser();

        candidate = new Candidate();
        candidate.setId(1);
        candidate.setTenantId(TENANT_ID);
        candidate.setName("John Doe");
        candidate.setMobile("9876543210");
        candidate.setEmail("john@example.com");
        candidate.setClient("Test Client");
        candidate.setResumePresent(false);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void setDefaultAuthenticatedUser() {
        AuthenticatedUser user =
                new AuthenticatedUser(
                        1,
                        "test-manager",
                        "management",
                        TENANT_ID,
                        Set.of(
                                "candidate.view",
                                "candidate.create",
                                "candidate.edit",
                                "candidate.move",
                                "bulk.manage",
                                "candidate.delete"
                        )
                );

        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(
                        user,
                        null,
                        List.of(
                                new SimpleGrantedAuthority("candidate.view"),
                                new SimpleGrantedAuthority("candidate.create"),
                                new SimpleGrantedAuthority("candidate.edit"),
                                new SimpleGrantedAuthority("candidate.move"),
                                new SimpleGrantedAuthority("bulk.manage"),
                                new SimpleGrantedAuthority("candidate.delete")
                        )
                );

        SecurityContextHolder
                .getContext()
                .setAuthentication(authentication);
    }

    @Test
    void create_shouldReturnCandidate() throws Exception {

        when(candidateService.create(any(Candidate.class), any(), any()))
                .thenReturn(candidate);

        CandidateCreateRequest request = new CandidateCreateRequest();
        request.setName("John Doe");
        request.setMobile("9876543210");
        request.setEmail("john@example.com");
        request.setClient("Test Client");

        mockMvc.perform(
                        post("/api/v1/candidates")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.message").doesNotExist())
                .andExpect(jsonPath("$.data.name").value("John Doe"))
                .andExpect(jsonPath("$.data.email").value("john@example.com"))
                .andExpect(jsonPath("$.data.client").value("Test Client"));

        verify(candidateService)
                .create(any(Candidate.class), any(), any());
    }

    @Test
    void create_shouldReturn400WhenDuplicateEmailExists() throws Exception {
        when(candidateService.create(any(Candidate.class), any(), any()))
                .thenThrow(new IllegalArgumentException("Candidate already exists with email: john@example.com"));

        CandidateCreateRequest request = new CandidateCreateRequest();
        request.setName("John Doe");
        request.setMobile("9876543210");
        request.setEmail("john@example.com");
        request.setClient("Test Client");

        mockMvc.perform(
                        post("/api/v1/candidates")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"))
                .andExpect(jsonPath("$.message").value("Candidate already exists with email: john@example.com"));
    }

    @Test
    void update_shouldReturn400WhenEmailCollidesWithAnotherCandidate() throws Exception {
        when(candidateService.getById(eq(1), eq(TENANT_ID))).thenReturn(candidate);
        when(candidateService.update(any(Candidate.class), eq(TENANT_ID), any(), any()))
                .thenThrow(new IllegalArgumentException("Candidate already exists with email: other@example.com"));

        CandidateUpdateRequest request = new CandidateUpdateRequest();
        request.setEmail("other@example.com");

        mockMvc.perform(
                        put("/api/v1/candidates/1")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"))
                .andExpect(jsonPath("$.message").value("Candidate already exists with email: other@example.com"));
    }

    @Test
    void list_shouldReturnPagedCandidates() throws Exception {

        Candidate candidate1 = new Candidate();
        candidate1.setId(1);
        candidate1.setTenantId(TENANT_ID);
        candidate1.setName("John Doe");
        candidate1.setMobile("9876543210");
        candidate1.setEmail("john@example.com");
        candidate1.setClient("Client A");
        candidate1.setResumePresent(false);

        Candidate candidate2 = new Candidate();
        candidate2.setId(2);
        candidate2.setTenantId(TENANT_ID);
        candidate2.setName("Jane Doe");
        candidate2.setMobile("9876543211");
        candidate2.setEmail("jane@example.com");
        candidate2.setClient("Client B");
        candidate2.setResumePresent(false);

        Page<Candidate> candidatePage =
                new PageImpl<>(
                        List.of(candidate1, candidate2),
                        PageRequest.of(0, 2),
                        5
                );

        when(candidateService.listAll(
                eq(TENANT_ID),
                any(Pageable.class)
        )).thenReturn(candidatePage);

        mockMvc.perform(
                        get("/api/v1/candidates")
                                .header("X-Tenant-ID", TENANT_ID)
                                .param("page", "1")
                                .param("size", "2")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].name").value("John Doe"))
                .andExpect(jsonPath("$.data.items[1].name").value("Jane Doe"))
                .andExpect(jsonPath("$.data.total").value(5))
                .andExpect(jsonPath("$.data.size").value(2))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.pages").value(3));

        verify(candidateService)
                .listAll(eq(TENANT_ID), any(Pageable.class));
    }

    @Test
    void list_externalPageOne_mapsToInternalSpringPageZero() throws Exception {

        Page<Candidate> candidatePage =
                new PageImpl<>(List.of(candidate), PageRequest.of(0, 20), 1);

        when(candidateService.listAll(eq(TENANT_ID), any(Pageable.class)))
                .thenReturn(candidatePage);

        mockMvc.perform(
                        get("/api/v1/candidates")
                                .header("X-Tenant-ID", TENANT_ID)
                                .param("page", "1")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(1));

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(candidateService).listAll(eq(TENANT_ID), pageableCaptor.capture());
        assertEquals(0, pageableCaptor.getValue().getPageNumber());
    }

    @Test
    void list_externalPageTwo_mapsToInternalSpringPageOneAndEchoesPageTwo() throws Exception {

        Candidate candidate3 = new Candidate();
        candidate3.setId(3);
        candidate3.setTenantId(TENANT_ID);
        candidate3.setName("Third Candidate");

        Page<Candidate> candidatePage =
                new PageImpl<>(List.of(candidate3), PageRequest.of(1, 2), 5);

        when(candidateService.listAll(eq(TENANT_ID), any(Pageable.class)))
                .thenReturn(candidatePage);

        mockMvc.perform(
                        get("/api/v1/candidates")
                                .header("X-Tenant-ID", TENANT_ID)
                                .param("page", "2")
                                .param("size", "2")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].name").value("Third Candidate"))
                .andExpect(jsonPath("$.data.page").value(2))
                .andExpect(jsonPath("$.data.size").value(2))
                .andExpect(jsonPath("$.data.total").value(5))
                .andExpect(jsonPath("$.data.pages").value(3));

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(candidateService).listAll(eq(TENANT_ID), pageableCaptor.capture());
        assertEquals(1, pageableCaptor.getValue().getPageNumber());
    }

    @Test
    void list_pageZero_isRejectedAsInvalid() throws Exception {

        mockMvc.perform(
                        get("/api/v1/candidates")
                                .header("X-Tenant-ID", TENANT_ID)
                                .param("page", "0")
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(candidateService);
    }

    @Test
    void list_emptyResult_returnsEmptyItemsZeroTotalAndZeroPages() throws Exception {

        Page<Candidate> emptyPage =
                new PageImpl<>(List.of(), PageRequest.of(0, 20), 0);

        when(candidateService.listAll(eq(TENANT_ID), any(Pageable.class)))
                .thenReturn(emptyPage);

        mockMvc.perform(
                        get("/api/v1/candidates")
                                .header("X-Tenant-ID", TENANT_ID)
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isArray())
                .andExpect(jsonPath("$.data.items.length()").value(0))
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.pages").value(0));
    }

    @Test
    void search_pageZero_isRejectedAsInvalid() throws Exception {

        mockMvc.perform(
                        get("/api/v1/candidates/search")
                                .header("X-Tenant-ID", TENANT_ID)
                                .param("page", "0")
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(candidateService);
    }

    @Test
    void getById_shouldReturnCandidate() throws Exception {

        when(candidateService.getById(1, TENANT_ID))
                .thenReturn(candidate);

        mockMvc.perform(
                        get("/api/v1/candidates/1")
                                .header("X-Tenant-ID", TENANT_ID)
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.name").value("John Doe"))
                .andExpect(jsonPath("$.data.email").value("john@example.com"));

        verify(candidateService)
                .getById(1, TENANT_ID);
    }

    @Test
    void update_shouldReturnUpdatedCandidate() throws Exception {

        when(candidateService.getById(1, TENANT_ID))
                .thenReturn(candidate);

        when(candidateService.update(
                any(Candidate.class),
                eq(TENANT_ID),
                any(),
                any()
        )).thenAnswer(invocation -> invocation.getArgument(0));

        CandidateUpdateRequest request = new CandidateUpdateRequest();
        request.setName("John Updated");

        mockMvc.perform(
                        put("/api/v1/candidates/1")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.name").value("John Updated"));

        verify(candidateService)
                .getById(1, TENANT_ID);

        verify(candidateService)
                .update(any(Candidate.class), eq(TENANT_ID), any(), any());
    }

    @Test
    void delete_shouldReturnNoContent() throws Exception {

        doNothing()
                .when(candidateService)
                .delete(eq(1), eq(TENANT_ID), eq("test-manager"), any());

        mockMvc.perform(
                        delete("/api/v1/candidates/1")
                                .header("X-Tenant-ID", TENANT_ID)
                )
                .andExpect(status().isNoContent());

        verify(candidateService)
                .delete(eq(1), eq(TENANT_ID), eq("test-manager"), any());
    }

    @Test
    void search_shouldReturnMatchingCandidates() throws Exception {

        Candidate candidate1 = new Candidate();
        candidate1.setId(10);
        candidate1.setTenantId(TENANT_ID);
        candidate1.setName("John Developer");
        candidate1.setMobile("9876543210");
        candidate1.setEmail("john@example.com");
        candidate1.setClient("Client A");
        candidate1.setSkills("Java Spring Boot");
        candidate1.setResumePresent(false);

        Candidate candidate2 = new Candidate();
        candidate2.setId(9);
        candidate2.setTenantId(TENANT_ID);
        candidate2.setName("Jane Developer");
        candidate2.setMobile("9876543211");
        candidate2.setEmail("jane@example.com");
        candidate2.setClient("Client A");
        candidate2.setSkills("Java Spring");
        candidate2.setResumePresent(false);

        Page<Candidate> candidatePage =
                new PageImpl<>(
                        List.of(candidate1, candidate2),
                        PageRequest.of(0, 20),
                        2
                );

        when(candidateService.search(
                eq(TENANT_ID),
                eq("Java"),
                isNull(),
                eq("Client A"),
                isNull(),
                isNull(),
                isNull(),
                eq(false),
                any(Pageable.class)
        )).thenReturn(candidatePage);

        mockMvc.perform(
                        get("/api/v1/candidates/search")
                                .header("X-Tenant-ID", TENANT_ID)
                                .param("q", "Java")
                                .param("client", "Client A")
                                .param("page", "1")
                                .param("size", "20")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].name").value("John Developer"))
                .andExpect(jsonPath("$.data.items[1].name").value("Jane Developer"))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.pages").value(1));

        verify(candidateService).search(
                eq(TENANT_ID),
                eq("Java"),
                isNull(),
                eq("Client A"),
                isNull(),
                isNull(),
                isNull(),
                eq(false),
                any(Pageable.class)
        );
    }

    @Test
    void search_externalPageTwo_mapsToInternalSpringPageOne() throws Exception {

        Candidate candidate = new Candidate();
        candidate.setId(20);
        candidate.setTenantId(TENANT_ID);
        candidate.setName("Second Page Developer");

        Page<Candidate> candidatePage =
                new PageImpl<>(List.of(candidate), PageRequest.of(1, 1), 2);

        when(candidateService.search(
                eq(TENANT_ID), eq("Java"), isNull(), isNull(), isNull(), isNull(), isNull(), eq(false), any(Pageable.class)
        )).thenReturn(candidatePage);

        mockMvc.perform(
                        get("/api/v1/candidates/search")
                                .header("X-Tenant-ID", TENANT_ID)
                                .param("q", "Java")
                                .param("page", "2")
                                .param("size", "1")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].name").value("Second Page Developer"))
                .andExpect(jsonPath("$.data.page").value(2))
                .andExpect(jsonPath("$.data.size").value(1))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.pages").value(2));

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(candidateService).search(
                eq(TENANT_ID), eq("Java"), isNull(), isNull(), isNull(), isNull(), isNull(), eq(false),
                pageableCaptor.capture()
        );
        assertEquals(1, pageableCaptor.getValue().getPageNumber());
    }

    @Test
    void search_fresherBand_shouldUseInclusiveMinimum() throws Exception {

        Page<Candidate> candidatePage =
                new PageImpl<>(
                        List.of(),
                        PageRequest.of(0, 20),
                        0
                );

        when(candidateService.search(
                eq(TENANT_ID),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                eq(0.0),
                eq(2.0),
                eq(false),
                any(Pageable.class)
        )).thenReturn(candidatePage);

        mockMvc.perform(
                        get("/api/v1/candidates/search")
                                .header("X-Tenant-ID", TENANT_ID)
                                .param("experienceBand", "fresher")
                )
                .andExpect(status().isOk());

        verify(candidateService).search(
                eq(TENANT_ID),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                eq(0.0),
                eq(2.0),
                eq(false),
                any(Pageable.class)
        );
    }

    @Test
    void search_twoToFiveBand_shouldUseExclusiveMinimum() throws Exception {

        Page<Candidate> candidatePage =
                new PageImpl<>(
                        List.of(),
                        PageRequest.of(0, 20),
                        0
                );

        when(candidateService.search(
                eq(TENANT_ID),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                eq(2.0),
                eq(5.0),
                eq(true),
                any(Pageable.class)
        )).thenReturn(candidatePage);

        mockMvc.perform(
                        get("/api/v1/candidates/search")
                                .header("X-Tenant-ID", TENANT_ID)
                                .param("experienceBand", "2-5")
                )
                .andExpect(status().isOk());

        verify(candidateService).search(
                eq(TENANT_ID),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                eq(2.0),
                eq(5.0),
                eq(true),
                any(Pageable.class)
        );
    }

    @Test
    void export_shouldReturnCsvWithExpectedHeaders() throws Exception {

        String csvContent = "ID,Name,Email,Mobile,Experience (yrs),Client,Position,Recruiter,Date Created\r\n" +
                "1,John Doe,john@example.com,9876543210,5,ABC,Developer,recruiter1,2026-09-18\r\n";

        when(candidateExportService.exportCsv(eq(TENANT_ID), any()))
                .thenReturn(new ExportResult(csvContent.getBytes(StandardCharsets.UTF_8), 1, List.of()));

        mockMvc.perform(
                        get("/api/v1/candidates/export")
                                .header("X-Tenant-ID", TENANT_ID)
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
                .andExpect(content().string(
                        containsString(
                                "ID,Name,Email,Mobile,Experience (yrs),Client,Position,Recruiter,Date Created"
                        )
                ))
                .andExpect(content().string(
                        containsString(
                                "John Doe,john@example.com,9876543210"
                        )
                ));
    }

    @Test
    void export_shouldRejectMoreThanTenThousandRows() throws Exception {

        when(candidateExportService.exportCsv(eq(TENANT_ID), any()))
                .thenThrow(new IllegalArgumentException(
                        "10,001 candidates match — too many to export at once (limit 10,000). Narrow the filters and try again."
                ));

        mockMvc.perform(
                        get("/api/v1/candidates/export")
                                .header("X-Tenant-ID", TENANT_ID)
                )
                .andExpect(status().isBadRequest());
    }

    @Test
    void export_shouldReportMissingSelectedIds() throws Exception {

        String csvContent = "ID,Name,Email,Mobile,Experience (yrs),Client,Position,Recruiter,Date Created\r\n" +
                "1,Candidate 1,,,,,,,\r\n";

        when(candidateExportService.exportCsv(eq(TENANT_ID), any()))
                .thenReturn(new ExportResult(csvContent.getBytes(StandardCharsets.UTF_8), 1, List.of(2)));

        mockMvc.perform(
                        get("/api/v1/candidates/export")
                                .header("X-Tenant-ID", TENANT_ID)
                                .param("ids", "1,2")
                )
                .andExpect(status().isOk())
                .andExpect(header().string("X-Missing-Ids", "2"));
    }

    @Test
    void bulk_shouldAssignRecruiter() throws Exception {

        Map<String, Object> response = Map.of(
                "affected", 2,
                "skipped", List.of()
        );

        when(candidateService.bulk(
                eq(TENANT_ID),
                eq("assign"),
                eq(List.of(1, 2)),
                eq("recruiter1")
        )).thenReturn(response);

        BulkCandidateRequest request = new BulkCandidateRequest();
        request.setAction("assign");
        request.setIds(List.of(1, 2));
        request.setValue("recruiter1");

        mockMvc.perform(
                        post("/api/v1/candidates/bulk")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.message").value("2 candidate(s) updated"))
                .andExpect(jsonPath("$.data.affected").value(2))
                .andExpect(jsonPath("$.data.skipped").isArray())
                .andExpect(jsonPath("$.data.skipped.length()").value(0));

        verify(candidateService).bulk(
                eq(TENANT_ID),
                eq("assign"),
                eq(List.of(1, 2)),
                eq("recruiter1")
        );
    }

    @Test
    void bulk_shouldDeleteCandidates() throws Exception {

        Map<String, Object> response = Map.of(
                "affected", 2,
                "skipped", List.of()
        );

        when(candidateService.bulk(
                eq(TENANT_ID),
                eq("delete"),
                eq(List.of(1, 2)),
                isNull()
        )).thenReturn(response);

        BulkCandidateRequest request = new BulkCandidateRequest();
        request.setAction("delete");
        request.setIds(List.of(1, 2));

        mockMvc.perform(
                        post("/api/v1/candidates/bulk")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.affected").value(2))
                .andExpect(jsonPath("$.data.skipped").isArray())
                .andExpect(jsonPath("$.data.skipped.length()").value(0));

        verify(candidateService).bulk(
                eq(TENANT_ID),
                eq("delete"),
                eq(List.of(1, 2)),
                isNull()
        );
    }

    @Test
    void bulk_shouldReturnSkippedCandidates() throws Exception {

        Map<String, Object> response = Map.of(
                "affected", 1,
                "skipped", List.of(
                        Map.of(
                                "id", 2,
                                "reason", "Candidate not found"
                        )
                )
        );

        when(candidateService.bulk(
                eq(TENANT_ID),
                eq("assign"),
                eq(List.of(1, 2)),
                eq("recruiter1")
        )).thenReturn(response);

        BulkCandidateRequest request = new BulkCandidateRequest();
        request.setAction("assign");
        request.setIds(List.of(1, 2));
        request.setValue("recruiter1");

        mockMvc.perform(
                        post("/api/v1/candidates/bulk")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.message").value("1 candidate(s) updated"))
                .andExpect(jsonPath("$.data.affected").value(1))
                .andExpect(jsonPath("$.data.skipped").isArray())
                .andExpect(jsonPath("$.data.skipped[0].id").value(2))
                .andExpect(jsonPath("$.data.skipped[0].reason").value("Candidate not found"));
    }

    @Test
    void bulk_shouldRejectEmptyIds() throws Exception {

        BulkCandidateRequest request = new BulkCandidateRequest();
        request.setAction("assign");
        request.setIds(List.of());
        request.setValue("recruiter1");

        mockMvc.perform(
                        post("/api/v1/candidates/bulk")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(candidateService);
    }

    @Test
    void bulk_shouldRejectMissingAction() throws Exception {

        BulkCandidateRequest request = new BulkCandidateRequest();
        request.setIds(List.of(1));
        request.setValue("recruiter1");

        mockMvc.perform(
                        post("/api/v1/candidates/bulk")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(candidateService);
    }

    @Test
    void bulk_shouldRejectMissingValueForAssign() throws Exception {

        BulkCandidateRequest request = new BulkCandidateRequest();
        request.setAction("assign");
        request.setIds(List.of(1));

        when(candidateService.bulk(
                eq(TENANT_ID),
                eq("assign"),
                eq(List.of(1)),
                isNull()
        )).thenThrow(
                new IllegalArgumentException(
                        "Value is required for bulk action: assign"
                )
        );

        mockMvc.perform(
                        post("/api/v1/candidates/bulk")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isBadRequest());

        verify(candidateService).bulk(
                eq(TENANT_ID),
                eq("assign"),
                eq(List.of(1)),
                isNull()
        );
    }

    @Test
    void bulk_shouldRejectUnknownAction() throws Exception {

        BulkCandidateRequest request = new BulkCandidateRequest();
        request.setAction("something");
        request.setIds(List.of(1));

        when(candidateService.bulk(
                eq(TENANT_ID),
                eq("something"),
                eq(List.of(1)),
                isNull()
        )).thenThrow(
                new IllegalArgumentException(
                        "Unknown bulk action: something"
                )
        );

        mockMvc.perform(
                        post("/api/v1/candidates/bulk")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isBadRequest());

        verify(candidateService).bulk(
                eq(TENANT_ID),
                eq("something"),
                eq(List.of(1)),
                isNull()
        );
    }

    @Test
    void bulk_shouldReturnBadRequestWhenServiceRejectsOperation() throws Exception {

        BulkCandidateRequest request = new BulkCandidateRequest();
        request.setAction("assign");
        request.setIds(List.of(1));
        request.setValue("recruiter1");

        when(candidateService.bulk(
                eq(TENANT_ID),
                eq("assign"),
                eq(List.of(1)),
                eq("recruiter1")
        )).thenThrow(
                new IllegalArgumentException(
                        "Invalid bulk operation"
                )
        );

        mockMvc.perform(
                        post("/api/v1/candidates/bulk")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isBadRequest());

        verify(candidateService).bulk(
                eq(TENANT_ID),
                eq("assign"),
                eq(List.of(1)),
                eq("recruiter1")
        );
    }

    @Test
    void shouldReturnCandidatesByRecruiter() throws Exception {
        Candidate c1 = new Candidate();
        c1.setId(2);
        c1.setName("Alice");

        Candidate c2 = new Candidate();
        c2.setId(1);
        c2.setName("Bob");

        given(candidateService.listByRecruiter(
                "tenant-a",
                "recruiter1"
        )).willReturn(List.of(c1, c2));

        mockMvc.perform(
                        get("/api/v1/candidates/by-recruiter/recruiter1")
                                .header("X-Tenant-ID", "tenant-a")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data[0].id").value(2))
                .andExpect(jsonPath("$.data[0].name").value("Alice"))
                .andExpect(jsonPath("$.data[1].id").value(1))
                .andExpect(jsonPath("$.data[1].name").value("Bob"));

        then(candidateService).should().listByRecruiter(
                "tenant-a",
                "recruiter1"
        );
    }

    @Test
    void shouldReturnEmptyListWhenRecruiterHasNoCandidates() throws Exception {
        given(candidateService.listByRecruiter(
                "tenant-a",
                "unknown-recruiter"
        )).willReturn(List.of());

        mockMvc.perform(
                        get("/api/v1/candidates/by-recruiter/unknown-recruiter")
                                .header("X-Tenant-ID", "tenant-a")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data.length()").value(0));

        then(candidateService).should().listByRecruiter(
                "tenant-a",
                "unknown-recruiter"
        );
    }

    @Test
    void shouldTransferCandidates() throws Exception {

        given(candidateService.transfer(
                "tenant-a",
                "Recruiter-A",
                "Recruiter-B",
                List.of(1, 2, 3)
        )).willReturn(
                Map.of(
                        "affected", 3,
                        "from", "Recruiter-A",
                        "to", "Recruiter-B"
                )
        );

        mockMvc.perform(
                        post("/api/v1/candidates/transfer")
                                .header("X-Tenant-ID", "tenant-a")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                        {
                          "fromRecruiter": "Recruiter-A",
                          "toRecruiter": "Recruiter-B",
                          "ids": [1, 2, 3]
                        }
                        """)
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.message").value("Transferred 3 candidate(s) from Recruiter-A to Recruiter-B"))
                .andExpect(jsonPath("$.data.affected").value(3))
                .andExpect(jsonPath("$.data.from").value("Recruiter-A"))
                .andExpect(jsonPath("$.data.to").value("Recruiter-B"));
    }

    @Test
    void transfer_nothingToMove_is404() throws Exception {

        given(candidateService.transfer("tenant-a", "Recruiter-A", "Recruiter-B", List.of(7)))
                .willThrow(new NoCandidatesToTransferException(
                        "None of the selected candidates belong to recruiter: Recruiter-A"));

        mockMvc.perform(
                        post("/api/v1/candidates/transfer")
                                .header("X-Tenant-ID", "tenant-a")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                        {"fromRecruiter": "Recruiter-A", "toRecruiter": "Recruiter-B", "ids": [7]}
                        """)
                )
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NO_CANDIDATES_TO_TRANSFER"))
                .andExpect(jsonPath("$.message")
                        .value("None of the selected candidates belong to recruiter: Recruiter-A"));
    }

    @Test
    void transfer_sameRecruiter_staysA400() throws Exception {

        given(candidateService.transfer("tenant-a", "Recruiter-A", "Recruiter-A", null))
                .willThrow(new InvalidRecruiterTransferException("Source and target recruiters must be different"));

        mockMvc.perform(
                        post("/api/v1/candidates/transfer")
                                .header("X-Tenant-ID", "tenant-a")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                        {"fromRecruiter": "Recruiter-A", "toRecruiter": "Recruiter-A", "ids": null}
                        """)
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"));
    }

    @Test
    void shouldRejectTransferWhenRecruitersAreMissing() throws Exception {

        mockMvc.perform(
                        post("/api/v1/candidates/transfer")
                                .header("X-Tenant-ID", "tenant-a")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                        {
                          "fromRecruiter": "",
                          "toRecruiter": "",
                          "ids": [1]
                        }
                        """)
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(candidateService);
    }

    @Test
    void shouldDownloadCandidateResume() throws Exception {

        byte[] pdf =
                "%PDF-1.7\nsample".getBytes(
                        java.nio.charset.StandardCharsets.UTF_8
                );

        given(candidateService.getResume(
                eq(1),
                eq("tenant-a"),
                any()
        )).willReturn(
                new CandidateService.ResumeDownloadData(
                        pdf,
                        "John_Doe_resume",
                        "application/pdf",
                        "pdf"
                )
        );

        mockMvc.perform(
                        get("/api/v1/candidates/1/resume")
                                .header("X-Tenant-ID", "tenant-a")
                )
                .andExpect(status().isOk())
                .andExpect(
                        content().contentType(
                                MediaType.APPLICATION_PDF
                        )
                )
                .andExpect(
                        header().string(
                                HttpHeaders.CONTENT_DISPOSITION,
                                "attachment; filename=\"John_Doe_resume.pdf\""
                        )
                )
                .andExpect(
                        content().bytes(pdf)
                );
    }

    @Test
    void shouldPassTenantIdWhenDownloadingResume() throws Exception {

        byte[] pdf =
                "%PDF-1.7".getBytes(
                        java.nio.charset.StandardCharsets.UTF_8
                );

        given(candidateService.getResume(
                eq(25),
                eq(TENANT_ID),
                any()
        )).willReturn(
                new CandidateService.ResumeDownloadData(
                        pdf,
                        "Candidate_resume",
                        "application/pdf",
                        "pdf"
                )
        );

        mockMvc.perform(
                        get("/api/v1/candidates/25/resume")
                                .header("X-Tenant-ID", TENANT_ID)
                )
                .andExpect(status().isOk());

        then(candidateService)
                .should()
                .getResume(eq(25), eq(TENANT_ID), any());
    }

    @Test
    void shouldReturn404WhenCandidateHasNoResume() throws Exception {
        given(candidateService.getResume(
                eq(10),
                eq(TENANT_ID),
                any()
        )).willThrow(
                new ResumeNotFoundException("Resume not found for candidate: 10")
        );

        mockMvc.perform(
                        get("/api/v1/candidates/10/resume")
                                .header("X-Tenant-ID", TENANT_ID)
                )
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("RESUME_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Resume not found for candidate: 10"));

        then(candidateService)
                .should()
                .getResume(eq(10), eq(TENANT_ID), any());
    }

    @Test
    void transferCandidate_successfulTransfer_returnsOkWithCandidateResponse() throws Exception {
        Candidate transferred = new Candidate();
        transferred.setId(1);
        transferred.setTenantId(TENANT_ID);
        transferred.setName("John Doe");
        transferred.setRecruiter("new.recruiter");

        given(candidateService.transferSingle(eq(1), eq("new.recruiter"), eq(TENANT_ID)))
                .willReturn(transferred);

        mockMvc.perform(
                        post("/api/v1/candidates/1/transfer")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"recruiter\":\"new.recruiter\"}")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.id").value(1))
                .andExpect(jsonPath("$.data.recruiter").value("new.recruiter"));
    }

    @Test
    void transferCandidate_candidateNotFound_returns404() throws Exception {
        given(candidateService.transferSingle(eq(999), eq("new.recruiter"), eq(TENANT_ID)))
                .willThrow(new com.handigital.talenthiring.candidateservice.exception.CandidateNotFoundException("Candidate not found: 999"));

        mockMvc.perform(
                        post("/api/v1/candidates/999/transfer")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"to_recruiter\":\"new.recruiter\"}")
                )
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("CANDIDATE_NOT_FOUND"));
    }

    @Test
    void transferCandidate_unauthorizedCaller_returns403() throws Exception {
        AuthenticatedUser userWithoutPermission = new AuthenticatedUser(
                2, "view-only", "recruiter", TENANT_ID, Set.of("candidate.view")
        );
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                userWithoutPermission, null, List.of(new SimpleGrantedAuthority("candidate.view"))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);

        mockMvc.perform(
                        post("/api/v1/candidates/1/transfer")
                                .header("X-Tenant-ID", TENANT_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"recruiter\":\"new.recruiter\"}")
                )
                .andExpect(status().isForbidden());
    }
}
