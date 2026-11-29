package com.handigital.talenthiring.candidateservice.service;

import com.handigital.talenthiring.candidateservice.client.DocumentClientResponse;
import com.handigital.talenthiring.candidateservice.client.DocumentServiceClient;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.repository.CandidateRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Safe, application-level, restartable migration of existing candidates whose
 * resume still only lives in the legacy {@code resume} BYTEA column, one
 * small batch (each candidate in its own transaction) at a time — never one
 * huge transaction, and never a SQL-only migration that fabricates Document
 * Service metadata without actually uploading bytes (that is exactly the
 * unsafe pattern a prior migration was found to use, and this deliberately
 * avoids it).
 *
 * For every candidate processed: read the existing bytes, upload them to the
 * REAL Document Service, verify the returned checksum against a checksum
 * computed locally from those same bytes, and only then save
 * {@code resumeDocumentId}. The original {@code resume} column is never
 * modified or cleared — this migration only ever adds a
 * {@code resumeDocumentId}, so a failed or partial run can always be
 * re-run safely, and nothing is lost if it is not.
 */
@Service
public class CandidateResumeMigrationService {

    private static final Logger log = LoggerFactory.getLogger(CandidateResumeMigrationService.class);

    private final CandidateRepository candidateRepository;
    private final DocumentServiceClient documentServiceClient;
    private final TransactionTemplate transactionTemplate;

    public CandidateResumeMigrationService(
            CandidateRepository candidateRepository,
            DocumentServiceClient documentServiceClient,
            TransactionTemplate transactionTemplate
    ) {
        this.candidateRepository = candidateRepository;
        this.documentServiceClient = documentServiceClient;
        this.transactionTemplate = transactionTemplate;
    }

    public MigrationResult migrateBatch(String tenantId, int batchSize, String authorization) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("Tenant ID is required");
        }
        if (batchSize <= 0 || batchSize > 500) {
            throw new IllegalArgumentException("batchSize must be between 1 and 500");
        }

        List<Candidate> candidates = candidateRepository
                .findByTenantIdAndResumeDocumentIdIsNullAndResumeIsNotNullOrderByIdAsc(
                        tenantId, PageRequest.of(0, batchSize)
                );

        int migrated = 0;
        List<String> failures = new ArrayList<>();

        for (Candidate candidate : candidates) {
            Integer candidateId = candidate.getId();
            try {
                boolean didMigrate = Boolean.TRUE.equals(
                        transactionTemplate.execute(status -> migrateOne(candidateId, tenantId, authorization))
                );
                if (didMigrate) {
                    migrated++;
                }
            } catch (Exception ex) {
                // The original resume bytes are untouched either way — this
                // candidate is simply picked up again on the next run.
                log.error("Resume migration failed for candidate {} (tenant {}); original resume bytes untouched, safe to retry",
                        candidateId, tenantId, ex);
                failures.add(candidateId + ": " + ex.getMessage());
            }
        }

        return new MigrationResult(candidates.size(), migrated, failures.size(), failures);
    }

    /**
     * Runs in its own transaction (via {@link #transactionTemplate}, not
     * {@code @Transactional} — this is called from a loop within the same
     * bean, where self-invocation would silently skip Spring's proxy).
     *
     * @return true if this candidate now has a resumeDocumentId (either
     * migrated just now, or found already migrated by a concurrent/earlier
     * run — idempotent either way).
     */
    private boolean migrateOne(Integer candidateId, String tenantId, String authorization) {
        Candidate candidate = candidateRepository.findByIdAndTenantId(candidateId, tenantId).orElse(null);
        if (candidate == null) {
            // Deleted since the batch was read — nothing to migrate.
            return false;
        }
        if (candidate.getResumeDocumentId() != null) {
            // Already migrated (e.g. a concurrent/previous run) — idempotent no-op.
            return true;
        }

        byte[] resume = candidate.getResume();
        if (resume == null || resume.length == 0) {
            return false;
        }

        String expectedChecksum = sha256Hex(resume);

        ResumeTypeSniffer.ResumeType resumeType = ResumeTypeSniffer.sniff(resume);
        String filename = ResumeTypeSniffer.buildSafeResumeName(candidate.getName())
                + "_resume." + resumeType.extension();

        DocumentClientResponse response = documentServiceClient.uploadDocument(
                candidateId.toString(), filename, resumeType.mediaType(), resume, authorization
        );

        if (response.checksum() != null && !expectedChecksum.equalsIgnoreCase(response.checksum())) {
            throw new IllegalStateException(
                    "Checksum mismatch after upload for candidate " + candidateId
                            + " (expected " + expectedChecksum + ", Document Service reports " + response.checksum() + ")"
            );
        }

        candidate.setResumeDocumentId(response.documentId());
        candidate.setResumePresent(true);
        candidateRepository.save(candidate);

        log.info("Migrated resume for candidate {} (tenant {}) -> documentId {}", candidateId, tenantId, response.documentId());
        return true;
    }

    private String sha256Hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }

    public record MigrationResult(
            int candidatesConsidered,
            int migrated,
            int failed,
            List<String> failures
    ) {
    }
}
