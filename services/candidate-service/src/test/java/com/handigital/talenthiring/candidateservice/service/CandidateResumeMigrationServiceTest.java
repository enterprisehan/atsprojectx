package com.handigital.talenthiring.candidateservice.service;

import com.handigital.talenthiring.candidateservice.client.DocumentClientResponse;
import com.handigital.talenthiring.candidateservice.client.DocumentServiceClient;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.exception.ExternalServiceException;
import com.handigital.talenthiring.candidateservice.repository.CandidateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Uses a real {@link TransactionTemplate} backed by a no-op transaction
 * manager mock (transactions aren't meaningfully testable without a real
 * database) purely so {@code migrateOne}'s per-candidate execution actually
 * runs — the per-record transaction boundary itself is exercised for real in
 * {@code CandidateServicePostgresIntegrationTest}-style live tests, not here.
 */
@ExtendWith(MockitoExtension.class)
class CandidateResumeMigrationServiceTest {

    @Mock
    private CandidateRepository candidateRepository;

    @Mock
    private DocumentServiceClient documentServiceClient;

    @Mock
    private PlatformTransactionManager transactionManager;

    private CandidateResumeMigrationService migrationService;

    private final String tenantId = "tenant-a";

    @BeforeEach
    void setUp() {
        migrationService = new CandidateResumeMigrationService(
                candidateRepository,
                documentServiceClient,
                new TransactionTemplate(transactionManager)
        );
    }

    private Candidate legacyCandidate(int id, byte[] resume) {
        Candidate candidate = new Candidate();
        candidate.setId(id);
        candidate.setTenantId(tenantId);
        candidate.setName("Legacy Candidate " + id);
        candidate.setResume(resume);
        candidate.setResumePresent(true);
        return candidate;
    }

    private String sha256Hex(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    @Test
    void migrateBatch_uploadsEachLegacyResumeAndSetsDocumentId() throws Exception {
        byte[] resumeBytes = "%PDF-1.4 legacy resume".getBytes();
        Candidate candidate = legacyCandidate(1, resumeBytes);
        UUID documentId = UUID.randomUUID();

        when(candidateRepository.findByTenantIdAndResumeDocumentIdIsNullAndResumeIsNotNullOrderByIdAsc(
                eq(tenantId), any(Pageable.class)))
                .thenReturn(List.of(candidate));
        when(candidateRepository.findByIdAndTenantId(1, tenantId)).thenReturn(Optional.of(candidate));
        when(documentServiceClient.uploadDocument(eq("1"), any(), any(), any(), eq("Bearer t")))
                .thenReturn(new DocumentClientResponse(documentId, "x.pdf", "application/pdf", 10L, sha256Hex(resumeBytes)));

        CandidateResumeMigrationService.MigrationResult result = migrationService.migrateBatch(tenantId, 50, "Bearer t");

        assertThat(result.candidatesConsidered()).isEqualTo(1);
        assertThat(result.migrated()).isEqualTo(1);
        assertThat(result.failed()).isZero();
        assertThat(candidate.getResumeDocumentId()).isEqualTo(documentId);
        assertThat(candidate.getResumePresent()).isTrue();
        // The original bytes are never touched by a migration.
        assertThat(candidate.getResume()).isEqualTo(resumeBytes);
        verify(candidateRepository).save(candidate);
    }

    @Test
    void migrateBatch_checksumMismatch_doesNotSaveDocumentIdAndReportsFailure() throws Exception {
        byte[] resumeBytes = "some resume bytes".getBytes();
        Candidate candidate = legacyCandidate(2, resumeBytes);
        UUID documentId = UUID.randomUUID();

        when(candidateRepository.findByTenantIdAndResumeDocumentIdIsNullAndResumeIsNotNullOrderByIdAsc(
                eq(tenantId), any(Pageable.class)))
                .thenReturn(List.of(candidate));
        when(candidateRepository.findByIdAndTenantId(2, tenantId)).thenReturn(Optional.of(candidate));
        when(documentServiceClient.uploadDocument(eq("2"), any(), any(), any(), eq("Bearer t")))
                .thenReturn(new DocumentClientResponse(documentId, "x.pdf", "application/pdf", 10L, "totally-different-checksum"));

        CandidateResumeMigrationService.MigrationResult result = migrationService.migrateBatch(tenantId, 50, "Bearer t");

        assertThat(result.migrated()).isZero();
        assertThat(result.failed()).isEqualTo(1);
        assertThat(result.failures().get(0)).contains("Checksum mismatch");
        assertThat(candidate.getResumeDocumentId()).isNull();
        verify(candidateRepository, never()).save(any());
    }

    @Test
    void migrateBatch_documentServiceUnavailable_leavesOriginalBytesAndReportsFailure() {
        byte[] resumeBytes = "resume".getBytes();
        Candidate candidate = legacyCandidate(3, resumeBytes);

        when(candidateRepository.findByTenantIdAndResumeDocumentIdIsNullAndResumeIsNotNullOrderByIdAsc(
                eq(tenantId), any(Pageable.class)))
                .thenReturn(List.of(candidate));
        when(candidateRepository.findByIdAndTenantId(3, tenantId)).thenReturn(Optional.of(candidate));
        when(documentServiceClient.uploadDocument(any(), any(), any(), any(), any()))
                .thenThrow(new ExternalServiceException("document-service down"));

        CandidateResumeMigrationService.MigrationResult result = migrationService.migrateBatch(tenantId, 50, "Bearer t");

        assertThat(result.failed()).isEqualTo(1);
        assertThat(candidate.getResume()).isEqualTo(resumeBytes);
        assertThat(candidate.getResumeDocumentId()).isNull();
    }

    @Test
    void migrateBatch_candidateAlreadyMigratedConcurrently_isIdempotentNoOp() {
        Candidate candidate = legacyCandidate(4, "resume".getBytes());
        UUID alreadyMigratedId = UUID.randomUUID();
        candidate.setResumeDocumentId(alreadyMigratedId);

        when(candidateRepository.findByTenantIdAndResumeDocumentIdIsNullAndResumeIsNotNullOrderByIdAsc(
                eq(tenantId), any(Pageable.class)))
                .thenReturn(List.of(candidate));
        when(candidateRepository.findByIdAndTenantId(4, tenantId)).thenReturn(Optional.of(candidate));

        CandidateResumeMigrationService.MigrationResult result = migrationService.migrateBatch(tenantId, 50, "Bearer t");

        assertThat(result.migrated()).isEqualTo(1);
        verifyNoInteractions(documentServiceClient);
        verify(candidateRepository, never()).save(any());
    }

    @Test
    void migrateBatch_oneFailureDoesNotBlockOthersInTheSameBatch() throws Exception {
        byte[] goodBytes = "good resume".getBytes();
        Candidate failing = legacyCandidate(5, "bad resume".getBytes());
        Candidate succeeding = legacyCandidate(6, goodBytes);
        UUID documentId = UUID.randomUUID();

        when(candidateRepository.findByTenantIdAndResumeDocumentIdIsNullAndResumeIsNotNullOrderByIdAsc(
                eq(tenantId), any(Pageable.class)))
                .thenReturn(List.of(failing, succeeding));
        when(candidateRepository.findByIdAndTenantId(5, tenantId)).thenReturn(Optional.of(failing));
        when(candidateRepository.findByIdAndTenantId(6, tenantId)).thenReturn(Optional.of(succeeding));
        when(documentServiceClient.uploadDocument(eq("5"), any(), any(), any(), any()))
                .thenThrow(new ExternalServiceException("down"));
        when(documentServiceClient.uploadDocument(eq("6"), any(), any(), any(), any()))
                .thenReturn(new DocumentClientResponse(documentId, "x.pdf", "application/pdf", 10L, sha256Hex(goodBytes)));

        CandidateResumeMigrationService.MigrationResult result = migrationService.migrateBatch(tenantId, 50, "Bearer t");

        assertThat(result.candidatesConsidered()).isEqualTo(2);
        assertThat(result.migrated()).isEqualTo(1);
        assertThat(result.failed()).isEqualTo(1);
        assertThat(succeeding.getResumeDocumentId()).isEqualTo(documentId);
        assertThat(failing.getResumeDocumentId()).isNull();
    }

    @Test
    void migrateBatch_invalidBatchSize_throwsIllegalArgumentException() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> migrationService.migrateBatch(tenantId, 0, "Bearer t"))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> migrationService.migrateBatch(tenantId, 501, "Bearer t"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(candidateRepository, documentServiceClient);
    }
}
