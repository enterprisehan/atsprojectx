package com.handigital.talenthiring.candidateservice.repository;

import com.handigital.talenthiring.candidateservice.dto.export.CandidateExportProjection;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.Collection;

public interface CandidateRepositoryCustom {

    Page<Candidate> search(
            String tenantId,
            String q,
            String recruiter,
            String client,
            Collection<Integer> ids,
            Double experienceMin,
            Double experienceMax,
            boolean experienceMinExclusive,
            Pageable pageable
    );

    Page<CandidateExportProjection> searchForExport(
            String tenantId,
            String q,
            String recruiter,
            String client,
            Collection<Integer> ids,
            Double experienceMin,
            Double experienceMax,
            boolean experienceMinExclusive,
            Pageable pageable
    );
}