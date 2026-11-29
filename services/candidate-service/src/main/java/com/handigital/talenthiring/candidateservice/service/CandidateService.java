package com.handigital.talenthiring.candidateservice.service;

import com.handigital.talenthiring.candidateservice.entity.Candidate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.Collection;
import java.util.List;
import java.util.Map;

public interface CandidateService {

    Candidate getById(
            Integer candidateId,
            String tenantId
    );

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

    boolean exists(
            Integer candidateId,
            String tenantId
    );

    Candidate getByEmail(
            String email,
            String tenantId
    );

    /**
     * @param resumeBase64  the request's raw {@code resume} field (Base64), or
     *                      null/blank if none was supplied. Decoded, validated,
     *                      and uploaded to Document Service here (never stored
     *                      as BYTEA for new uploads) once the candidate has a
     *                      real ID.
     * @param authorization the caller's own {@code Authorization} bearer value,
     *                      forwarded as-is to Document Service.
     */
    Candidate create(
            Candidate candidate,
            String resumeBase64,
            String authorization
    );

    /**
     * @param resumeBase64  the request's raw {@code resume} field (Base64), or
     *                      null/blank if the resume is not being replaced. When
     *                      present, the new document is uploaded and saved
     *                      before the previous one (if any) is deleted.
     * @param authorization the caller's own {@code Authorization} bearer value,
     *                      forwarded as-is to Document Service.
     */
    Candidate update(
            Candidate candidate,
            String tenantId,
            String resumeBase64,
            String authorization
    );

    int transferRecruiter(
            String tenantId,
            String fromRecruiter,
            String toRecruiter,
            Collection<Integer> candidateIds
    );

    Page<Candidate> listAll(
            String tenantId,
            Pageable pageable
    );

    Map<String, Object> bulk(
            String tenantId,
            String action,
            Collection<Integer> ids,
            String value
    );

    List<Candidate> listByRecruiter(
            String tenantId,
            String recruiter
    );

    Map<String, Object> transfer(
            String tenantId,
            String fromRecruiter,
            String toRecruiter,
            Collection<Integer> candidateIds
    );

    Candidate transferSingle(
            Integer candidateId,
            String targetRecruiter,
            String tenantId
    );

    /**
     * @param authorization the caller's own {@code Authorization} bearer value,
     *                      forwarded to Document Service to best-effort delete
     *                      the candidate's resume document, if any. Candidate
     *                      deletion still succeeds even if this fails.
     */
    void delete(
            Integer candidateId,
            String tenantId,
            String actorUsername,
            String authorization
    );

    /**
     * @param authorization the caller's own {@code Authorization} bearer value,
     *                      forwarded to Document Service when the candidate has
     *                      a {@code resumeDocumentId}. Falls back to the legacy
     *                      {@code resume} BYTEA column — TEMPORARY, only for
     *                      candidates not yet migrated to Document Service.
     */
    ResumeDownloadData getResume(
            Integer candidateId,
            String tenantId,
            String authorization
    );

    record ResumeDownloadData(
            byte[] data,
            String filename,
            String mediaType,
            String extension
    ) {
    }
}
