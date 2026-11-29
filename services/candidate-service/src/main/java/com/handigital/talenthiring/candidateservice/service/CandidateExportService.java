package com.handigital.talenthiring.candidateservice.service;

import com.handigital.talenthiring.candidateservice.dto.export.ExportResult;
import com.handigital.talenthiring.candidateservice.dto.search.CandidateSearchCriteria;

import java.io.OutputStream;

public interface CandidateExportService {

    ExportResult exportCsv(
            String tenantId,
            CandidateSearchCriteria criteria
    );

    void exportCsv(
            String tenantId,
            CandidateSearchCriteria criteria,
            OutputStream outputStream
    );
}
