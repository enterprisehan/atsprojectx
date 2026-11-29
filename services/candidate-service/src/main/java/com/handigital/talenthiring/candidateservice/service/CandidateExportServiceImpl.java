package com.handigital.talenthiring.candidateservice.service;

import com.handigital.talenthiring.candidateservice.dto.export.CandidateExportProjection;
import com.handigital.talenthiring.candidateservice.dto.export.ExportResult;
import com.handigital.talenthiring.candidateservice.dto.search.CandidateSearchCriteria;
import com.handigital.talenthiring.candidateservice.exception.CandidateExportException;
import com.handigital.talenthiring.candidateservice.exception.ExportLimitExceededException;
import com.handigital.talenthiring.candidateservice.repository.CandidateRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class CandidateExportServiceImpl implements CandidateExportService {

    public static final int EXPORT_MAX_ROWS = 10_000;
    public static final int CHUNK_SIZE = 1_000;

    public static final String CSV_HEADER =
            "ID,Name,Email,Mobile,Experience (yrs),Client,Position,Recruiter,Date Created\r\n";

    private final CandidateRepository candidateRepository;

    public CandidateExportServiceImpl(CandidateRepository candidateRepository) {
        this.candidateRepository = candidateRepository;
    }

    @Override
    public ExportResult exportCsv(String tenantId, CandidateSearchCriteria criteria) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        List<Integer> missingIds = new ArrayList<>();

        long totalExported = streamToWriter(tenantId, criteria, baos, missingIds);

        return new ExportResult(
                baos.toByteArray(),
                totalExported,
                missingIds
        );
    }

    @Override
    public void exportCsv(String tenantId, CandidateSearchCriteria criteria, OutputStream outputStream) {
        streamToWriter(tenantId, criteria, outputStream, new ArrayList<>());
    }

    private long streamToWriter(
            String tenantId,
            CandidateSearchCriteria criteria,
            OutputStream outputStream,
            List<Integer> missingIdsOutput
    ) {
        Set<Integer> foundIds = new HashSet<>();

        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(outputStream, StandardCharsets.UTF_8)
        )) {
            writer.write(CSV_HEADER);

            // Fetch the first chunk to inspect total matching elements and handle initial rows
            Page<CandidateExportProjection> firstPage = candidateRepository.searchForExport(
                    tenantId,
                    criteria.q(),
                    criteria.recruiter(),
                    criteria.client(),
                    criteria.ids(),
                    criteria.experienceMin(),
                    criteria.experienceMax(),
                    criteria.experienceMinExclusive(),
                    PageRequest.of(0, CHUNK_SIZE)
            );

            long total = firstPage.getTotalElements();

            if (total > EXPORT_MAX_ROWS) {
                throw new ExportLimitExceededException(total, EXPORT_MAX_ROWS);
            }

            if (total == 0) {
                writer.flush();
                if (criteria.ids() != null) {
                    missingIdsOutput.addAll(criteria.ids());
                }
                return 0;
            }

            // Write first chunk
            for (CandidateExportProjection candidate : firstPage.getContent()) {
                if (criteria.ids() != null) {
                    foundIds.add(candidate.id());
                }
                writer.write(formatCsvRow(candidate));
            }

            int totalPages = firstPage.getTotalPages();

            // Incrementally stream subsequent chunks if there are more than CHUNK_SIZE candidates
            for (int pageNumber = 1; pageNumber < totalPages; pageNumber++) {
                Page<CandidateExportProjection> page = candidateRepository.searchForExport(
                        tenantId,
                        criteria.q(),
                        criteria.recruiter(),
                        criteria.client(),
                        criteria.ids(),
                        criteria.experienceMin(),
                        criteria.experienceMax(),
                        criteria.experienceMinExclusive(),
                        PageRequest.of(pageNumber, CHUNK_SIZE)
                );

                for (CandidateExportProjection candidate : page.getContent()) {
                    if (criteria.ids() != null) {
                        foundIds.add(candidate.id());
                    }
                    writer.write(formatCsvRow(candidate));
                }
            }

            writer.flush();

            if (criteria.ids() != null) {
                for (Integer id : criteria.ids()) {
                    if (!foundIds.contains(id)) {
                        missingIdsOutput.add(id);
                    }
                }
            }

            return total;

        } catch (IOException e) {
            throw new CandidateExportException("Failed to stream candidate CSV export", e);
        }
    }

    public String formatCsvRow(CandidateExportProjection candidate) {
        StringBuilder row = new StringBuilder();

        row.append(csvValue(candidate.id()))
                .append(',')
                .append(csvValue(candidate.name()))
                .append(',')
                .append(csvValue(candidate.email()))
                .append(',')
                .append(csvValue(candidate.mobile()))
                .append(',')
                .append(csvValue(candidate.experience()))
                .append(',')
                .append(csvValue(candidate.client()))
                .append(',')
                .append(csvValue(candidate.position()))
                .append(',')
                .append(csvValue(
                        candidate.recruiter() != null
                                ? candidate.recruiter()
                                : candidate.management() != null
                                ? candidate.management()
                                : ""
                ))
                .append(',')
                .append(csvValue(
                        candidate.dateCreated() != null
                                ? candidate.dateCreated().toString()
                                : ""
                ))
                .append("\r\n");

        return row.toString();
    }

    public String csvValue(Object value) {
        if (value == null) {
            return "";
        }

        String text = String.valueOf(value);

        if (text.contains(",")
                || text.contains("\"")
                || text.contains("\r")
                || text.contains("\n")) {

            return "\"" + text.replace("\"", "\"\"") + "\"";
        }

        return text;
    }
}
