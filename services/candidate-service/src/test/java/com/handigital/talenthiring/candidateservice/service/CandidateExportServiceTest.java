package com.handigital.talenthiring.candidateservice.service;

import com.handigital.talenthiring.candidateservice.dto.export.CandidateExportProjection;
import com.handigital.talenthiring.candidateservice.dto.export.ExportResult;
import com.handigital.talenthiring.candidateservice.dto.search.CandidateSearchCriteria;
import com.handigital.talenthiring.candidateservice.repository.CandidateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CandidateExportServiceTest {

    @Mock
    private CandidateRepository candidateRepository;

    private CandidateExportServiceImpl exportService;

    private static final String TENANT_ID = "tenant-export-test";

    @BeforeEach
    void setUp() {
        exportService = new CandidateExportServiceImpl(candidateRepository);
    }

    @Test
    void exportCsv_shouldRejectWhenRowsExceedTenThousand() {
        CandidateSearchCriteria criteria = CandidateSearchCriteria.builder().build();

        when(candidateRepository.searchForExport(
                eq(TENANT_ID), any(), any(), any(), any(), any(), any(), eq(false), any(PageRequest.class)
        )).thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 1000), 10_001));

        assertThatThrownBy(() -> exportService.exportCsv(TENANT_ID, criteria))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("10,001 candidates match — too many to export at once (limit 10,000)");
    }

    @Test
    void exportCsv_shouldAllowExactlyTenThousandRows() {
        CandidateSearchCriteria criteria = CandidateSearchCriteria.builder().build();

        List<CandidateExportProjection> chunk = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            chunk.add(new CandidateExportProjection(
                    i, "Candidate " + i, "c" + i + "@example.com", "9999999999",
                    "5", "Client A", "Dev", "recruiter1", null, LocalDate.of(2026, 9, 1)
            ));
        }

        // Mock 10 pages of 1,000 rows each = 10,000 rows
        when(candidateRepository.searchForExport(
                eq(TENANT_ID), any(), any(), any(), any(), any(), any(), eq(false), any(PageRequest.class)
        )).thenReturn(new PageImpl<>(chunk, PageRequest.of(0, 1000), 10_000));

        ExportResult result = exportService.exportCsv(TENANT_ID, criteria);

        assertThat(result.totalRows()).isEqualTo(10_000);
        assertThat(result.data()).isNotEmpty();
    }

    @Test
    void exportCsv_shouldReportMissingCandidateIds() {
        CandidateSearchCriteria criteria = CandidateSearchCriteria.builder()
                .ids(List.of(101, 102, 103))
                .build();

        CandidateExportProjection p1 = new CandidateExportProjection(
                101, "Candidate 101", "c101@example.com", "1111111111",
                "3", "Client A", "Engineer", "recruiter1", null, LocalDate.now()
        );

        when(candidateRepository.searchForExport(
                eq(TENANT_ID), any(), any(), any(), eq(List.of(101, 102, 103)), any(), any(), eq(false), any(PageRequest.class)
        )).thenReturn(new PageImpl<>(List.of(p1), PageRequest.of(0, 1000), 1));

        ExportResult result = exportService.exportCsv(TENANT_ID, criteria);

        assertThat(result.totalRows()).isEqualTo(1);
        assertThat(result.missingIds()).containsExactly(102, 103);
    }

    @Test
    void exportCsv_shouldPreserveExactCsvSchemaAndHeaders() {
        CandidateSearchCriteria criteria = CandidateSearchCriteria.builder().build();

        CandidateExportProjection candidate = new CandidateExportProjection(
                1, "Jane Doe", "jane@example.com", "9876543210",
                "6.5", "Alpha Corp", "Tech Lead", "recruiter_jane", null, LocalDate.of(2026, 9, 20)
        );

        when(candidateRepository.searchForExport(
                eq(TENANT_ID), any(), any(), any(), any(), any(), any(), eq(false), any(PageRequest.class)
        )).thenReturn(new PageImpl<>(List.of(candidate), PageRequest.of(0, 1000), 1));

        ExportResult result = exportService.exportCsv(TENANT_ID, criteria);
        String csv = new String(result.data(), StandardCharsets.UTF_8);

        String expectedHeader = "ID,Name,Email,Mobile,Experience (yrs),Client,Position,Recruiter,Date Created\r\n";
        assertThat(csv).startsWith(expectedHeader);

        String expectedRow = "1,Jane Doe,jane@example.com,9876543210,6.5,Alpha Corp,Tech Lead,recruiter_jane,2026-09-20\r\n";
        assertThat(csv).contains(expectedRow);
    }

    @Test
    void exportCsv_shouldFallBackToManagementWhenRecruiterIsNull() {
        CandidateSearchCriteria criteria = CandidateSearchCriteria.builder().build();

        CandidateExportProjection candidate = new CandidateExportProjection(
                2, "Bob Smith", "bob@example.com", "9876543211",
                "4", "Beta Corp", "Senior Dev", null, "management_lead", LocalDate.of(2026, 9, 21)
        );

        when(candidateRepository.searchForExport(
                eq(TENANT_ID), any(), any(), any(), any(), any(), any(), eq(false), any(PageRequest.class)
        )).thenReturn(new PageImpl<>(List.of(candidate), PageRequest.of(0, 1000), 1));

        ExportResult result = exportService.exportCsv(TENANT_ID, criteria);
        String csv = new String(result.data(), StandardCharsets.UTF_8);

        assertThat(csv).contains("2,Bob Smith,bob@example.com,9876543211,4,Beta Corp,Senior Dev,management_lead,2026-09-21\r\n");
    }

    @Test
    void exportCsv_shouldEscapeCommasQuotesNewlinesAndUnicode() {
        CandidateSearchCriteria criteria = CandidateSearchCriteria.builder().build();

        CandidateExportProjection candidate = new CandidateExportProjection(
                3,
                "Doe, \"Johnny\"",
                "johnny@example.com",
                "9876543212",
                "5",
                "Global\nIndustries",
                "Lead, AI \"Engineer\"",
                "René Recruiter",
                null,
                LocalDate.of(2026, 9, 22)
        );

        when(candidateRepository.searchForExport(
                eq(TENANT_ID), any(), any(), any(), any(), any(), any(), eq(false), any(PageRequest.class)
        )).thenReturn(new PageImpl<>(List.of(candidate), PageRequest.of(0, 1000), 1));

        ExportResult result = exportService.exportCsv(TENANT_ID, criteria);
        String csv = new String(result.data(), StandardCharsets.UTF_8);

        // Commas and quotes escaped
        assertThat(csv).contains("\"Doe, \"\"Johnny\"\"\"");
        assertThat(csv).contains("\"Global\nIndustries\"");
        assertThat(csv).contains("\"Lead, AI \"\"Engineer\"\"\"");
        assertThat(csv).contains("René Recruiter");
    }

    @Test
    void exportCsv_shouldHandleNullFieldsGracefullyWithoutNullLiterals() {
        CandidateSearchCriteria criteria = CandidateSearchCriteria.builder().build();

        CandidateExportProjection candidate = new CandidateExportProjection(
                4, "Minimal Candidate", null, null,
                null, null, null, null, null, null
        );

        when(candidateRepository.searchForExport(
                eq(TENANT_ID), any(), any(), any(), any(), any(), any(), eq(false), any(PageRequest.class)
        )).thenReturn(new PageImpl<>(List.of(candidate), PageRequest.of(0, 1000), 1));

        ExportResult result = exportService.exportCsv(TENANT_ID, criteria);
        String csv = new String(result.data(), StandardCharsets.UTF_8);

        assertThat(csv).contains("4,Minimal Candidate,,,,,,,\r\n");
        assertThat(csv).doesNotContain("null");
    }

    @Test
    void exportCsv_shouldStreamDirectlyToOutputStream() {
        CandidateSearchCriteria criteria = CandidateSearchCriteria.builder().build();

        CandidateExportProjection candidate = new CandidateExportProjection(
                5, "Stream Candidate", "stream@example.com", "9999999999",
                "2", "Stream Client", "Dev", "recruiter1", null, LocalDate.of(2026, 9, 22)
        );

        when(candidateRepository.searchForExport(
                eq(TENANT_ID), any(), any(), any(), any(), any(), any(), eq(false), any(PageRequest.class)
        )).thenReturn(new PageImpl<>(List.of(candidate), PageRequest.of(0, 1000), 1));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        exportService.exportCsv(TENANT_ID, criteria, out);

        String csv = out.toString(StandardCharsets.UTF_8);
        assertThat(csv).contains("5,Stream Candidate,stream@example.com,9999999999,2,Stream Client,Dev,recruiter1,2026-09-22\r\n");
    }
}
