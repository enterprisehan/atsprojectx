package com.handigital.talenthiring.candidateservice.service;

import com.handigital.talenthiring.candidateservice.client.DocumentClientResponse;
import com.handigital.talenthiring.candidateservice.client.DocumentServiceClient;
import com.handigital.talenthiring.candidateservice.client.DownloadedDocument;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.entity.DeletedCandidate;
import com.handigital.talenthiring.candidateservice.exception.ExternalServiceException;
import com.handigital.talenthiring.candidateservice.exception.InvalidRecruiterTransferException;
import com.handigital.talenthiring.candidateservice.exception.NoCandidatesToTransferException;
import com.handigital.talenthiring.candidateservice.exception.ResumeSizeLimitExceededException;
import com.handigital.talenthiring.candidateservice.repository.CandidateRepository;
import com.handigital.talenthiring.candidateservice.repository.DeletedCandidateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.handigital.talenthiring.candidateservice.event.CandidateCreatedEvent;
import com.handigital.talenthiring.candidateservice.event.CandidateDeletedEvent;
import com.handigital.talenthiring.candidateservice.event.CandidateTransferredEvent;
import com.handigital.talenthiring.candidateservice.event.CandidateUpdatedEvent;
import com.handigital.talenthiring.candidateservice.exception.CandidateNotFoundException;
import com.handigital.talenthiring.candidateservice.exception.ResumeNotFoundException;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CandidateServiceTest {

    @Mock
    private CandidateRepository candidateRepository;

    @Mock
    private DeletedCandidateRepository deletedCandidateRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private DocumentServiceClient documentServiceClient;

    private CandidateServiceImpl candidateService;

    private final String tenantId = "tenant-a";

    @BeforeEach
    void setUp() {
        candidateService = new CandidateServiceImpl(
                candidateRepository,
                deletedCandidateRepository,
                documentServiceClient,
                eventPublisher
        );
    }

    // ---------------------------------------------------------
    // GET BY ID
    // ---------------------------------------------------------

    @Test
    void shouldGetCandidateById() {

        Candidate candidate = org.mockito.Mockito.mock(Candidate.class);

        when(candidateRepository.findByIdAndTenantId(1, tenantId))
                .thenReturn(Optional.of(candidate));

        Candidate result = candidateService.getById(1, tenantId);

        assertThat(result).isSameAs(candidate);

        verify(candidateRepository)
                .findByIdAndTenantId(1, tenantId);
    }

    @Test
    void shouldThrowExceptionWhenCandidateDoesNotExist() {

        when(candidateRepository.findByIdAndTenantId(999, tenantId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                candidateService.getById(999, tenantId)
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Candidate not found: 999");

        verify(candidateRepository)
                .findByIdAndTenantId(999, tenantId);
    }

    // ---------------------------------------------------------
    // EXISTS
    // ---------------------------------------------------------

    @Test
    void shouldCheckCandidateExists() {

        when(candidateRepository.existsByIdAndTenantId(1, tenantId))
                .thenReturn(true);

        boolean result = candidateService.exists(1, tenantId);

        assertThat(result).isTrue();

        verify(candidateRepository)
                .existsByIdAndTenantId(1, tenantId);
    }

    @Test
    void shouldReturnFalseWhenCandidateDoesNotExist() {

        when(candidateRepository.existsByIdAndTenantId(999, tenantId))
                .thenReturn(false);

        boolean result = candidateService.exists(999, tenantId);

        assertThat(result).isFalse();

        verify(candidateRepository)
                .existsByIdAndTenantId(999, tenantId);
    }

    // ---------------------------------------------------------
    // GET BY EMAIL
    // ---------------------------------------------------------

    @Test
    void shouldGetCandidateByEmail() {

        Candidate candidate = org.mockito.Mockito.mock(Candidate.class);

        when(candidateRepository.findFirstByTenantIdAndEmail(tenantId, "test@example.com"))
                .thenReturn(Optional.of(candidate));

        Candidate result = candidateService.getByEmail("test@example.com", tenantId);

        assertThat(result).isSameAs(candidate);

        verify(candidateRepository)
                .findFirstByTenantIdAndEmail(tenantId, "test@example.com");
    }

    @Test
    void shouldReturnNullWhenEmailDoesNotExist() {

        when(candidateRepository.findFirstByTenantIdAndEmail(tenantId, "missing@example.com"))
                .thenReturn(Optional.empty());

        Candidate result = candidateService.getByEmail("missing@example.com", tenantId);

        assertThat(result).isNull();

        verify(candidateRepository)
                .findFirstByTenantIdAndEmail(tenantId, "missing@example.com");
    }

    // ---------------------------------------------------------
    // CREATE CANDIDATE
    // ---------------------------------------------------------

    @Test
    void shouldCreateCandidate() {

        Candidate candidate = new Candidate();
        candidate.setTenantId(tenantId);
        candidate.setEmail("john@example.com");

        when(candidateRepository.save(candidate))
                .thenReturn(candidate);

        Candidate result = candidateService.create(candidate, null, null);

        assertThat(result).isSameAs(candidate);

        verify(candidateRepository)
                .save(candidate);
    }

    // ---------------------------------------------------------
    // UPDATE CANDIDATE
    // ---------------------------------------------------------

    @Test
    void shouldUpdateCandidate() {

        Candidate existing = new Candidate();
        existing.setId(1);
        existing.setTenantId(tenantId);

        Candidate update = new Candidate();
        update.setId(1);
        update.setName("Updated Name");

        when(candidateRepository.findByIdAndTenantId(1, tenantId))
                .thenReturn(Optional.of(existing));

        when(candidateRepository.save(update))
                .thenReturn(update);

        Candidate result = candidateService.update(update, tenantId, null, null);

        assertThat(result).isSameAs(update);
        assertThat(result.getTenantId()).isEqualTo(tenantId);

        verify(candidateRepository)
                .findByIdAndTenantId(1, tenantId);

        verify(candidateRepository)
                .save(update);
    }

    // ---------------------------------------------------------
    // DELETE CANDIDATE
    // ---------------------------------------------------------

    @Test
    void shouldDeleteCandidate() {

        Candidate candidate = new Candidate();
        candidate.setId(1);
        candidate.setTenantId(tenantId);

        when(candidateRepository.findByIdAndTenantId(1, tenantId))
                .thenReturn(Optional.of(candidate));

        candidateService.delete(1, tenantId, "manager1", null);

        verify(candidateRepository)
                .delete(candidate);
    }

    @Test
    void shouldThrowNotFoundWhenDeletingNonExistentCandidate() {

        when(candidateRepository.findByIdAndTenantId(999, tenantId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                candidateService.delete(999, tenantId, "manager1", null)
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Candidate not found: 999");

        verify(candidateRepository, never())
                .delete(any());
    }

    @Test
    void shouldArchiveCandidateWhenRequiredFieldsArePresent() {
        Candidate candidate = new Candidate();
        candidate.setId(1);
        candidate.setTenantId(tenantId);
        candidate.setName("John Doe");
        candidate.setEmail("john@example.com");
        candidate.setClient("Client A");
        candidate.setProfile("Developer");

        when(candidateRepository.findByIdAndTenantId(1, tenantId))
                .thenReturn(Optional.of(candidate));

        candidateService.delete(1, tenantId, "manager1", null);

        verify(deletedCandidateRepository).save(any(DeletedCandidate.class));
        verify(candidateRepository).delete(candidate);
    }

    // ---------------------------------------------------------
    // TRANSFER RECRUITER
    // ---------------------------------------------------------

    @Test
    void shouldTransferRecruiter() {

        List<Integer> ids = List.of(1, 2, 3);

        when(candidateRepository.transferRecruiter(
                tenantId,
                "recruiterA",
                "recruiterB",
                ids
        )).thenReturn(3);

        int result = candidateService.transferRecruiter(
                tenantId,
                "recruiterA",
                "recruiterB",
                ids
        );

        assertThat(result).isEqualTo(3);

        verify(candidateRepository)
                .transferRecruiter(
                        tenantId,
                        "recruiterA",
                        "recruiterB",
                        ids
                );
    }

    @Test
    void shouldReturnZeroWhenNoCandidatesWereTransferred() {

        int result = candidateService.transferRecruiter(
                tenantId,
                "recruiterA",
                "recruiterB",
                Collections.emptyList()
        );

        assertThat(result).isEqualTo(0);

        verify(candidateRepository, never())
                .transferRecruiter(any(), any(), any(), any());
    }

    @Test
    void shouldUseRepositoryForTenantScopedLookup() {
        Candidate candidate = org.mockito.Mockito.mock(Candidate.class);
        when(candidateRepository.findByIdAndTenantId(5, "tenant-42"))
                .thenReturn(Optional.of(candidate));

        Candidate result = candidateService.getById(5, "tenant-42");

        assertThat(result).isSameAs(candidate);

        verify(candidateRepository)
                .findByIdAndTenantId(5, "tenant-42");
    }

    // ---------------------------------------------------------
    // BULK OPERATIONS
    // ---------------------------------------------------------

    @Test
    void bulkShouldRejectWhenNoCandidatesSelected() {

        assertThatThrownBy(() ->
                candidateService.bulk(
                        tenantId,
                        "assign",
                        List.of(),
                        "recruiter1"
                )
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("No candidates selected");
    }

    @Test
    void bulkShouldRejectUnknownAction() {

        assertThatThrownBy(() ->
                candidateService.bulk(
                        tenantId,
                        "invalid_action",
                        List.of(1),
                        "value"
                )
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown bulk action: invalid_action");
    }

    @Test
    void bulkShouldRequireValueForAssignAction() {

        assertThatThrownBy(() ->
                candidateService.bulk(
                        tenantId,
                        "assign",
                        List.of(1),
                        ""
                )
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Value is required for bulk action: assign");
    }

    @Test
    void bulkShouldSkipMissingCandidate() {

        when(candidateRepository.findAllByTenantIdAndIdIn(
                tenantId,
                List.of(1)
        )).thenReturn(List.of());

        Map<String, Object> result = candidateService.bulk(
                tenantId,
                "assign",
                List.of(1),
                "recruiter1"
        );

        assertThat(result.get("affected")).isEqualTo(0);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> skipped =
                (List<Map<String, Object>>) result.get("skipped");

        assertThat(skipped).hasSize(1);
        assertThat(skipped.get(0).get("id")).isEqualTo(1);
        assertThat(skipped.get(0).get("reason")).isEqualTo("Candidate not found");
    }

    @Test
    void bulkShouldAssignRecruiter() {

        Candidate candidate = new Candidate();
        candidate.setId(1);
        candidate.setRecruiter("oldRecruiter");

        when(candidateRepository.findAllByTenantIdAndIdIn(
                tenantId,
                List.of(1)
        )).thenReturn(List.of(candidate));

        Map<String, Object> result = candidateService.bulk(
                tenantId,
                "assign",
                List.of(1),
                "newRecruiter"
        );

        assertThat(result.get("affected")).isEqualTo(1);
        assertThat(candidate.getRecruiter()).isEqualTo("newRecruiter");

        verify(candidateRepository).save(candidate);
    }

    @Test
    void bulkShouldDeleteCandidates() {

        Candidate candidate = new Candidate();
        candidate.setId(1);

        when(candidateRepository.findAllByTenantIdAndIdIn(
                tenantId,
                List.of(1)
        )).thenReturn(List.of(candidate));

        Map<String, Object> result = candidateService.bulk(
                tenantId,
                "delete",
                List.of(1),
                null
        );

        assertThat(result.get("affected")).isEqualTo(1);

        verify(candidateRepository).delete(candidate);
    }

    // ---------------------------------------------------------
    // RECRUITER LIST
    // ---------------------------------------------------------

    @Test
    void shouldListCandidatesByRecruiter() {

        Candidate c1 = new Candidate();
        c1.setId(2);
        c1.setRecruiter("recruiter1");

        Candidate c2 = new Candidate();
        c2.setId(1);
        c2.setRecruiter("recruiter1");

        when(candidateRepository.findAllByTenantIdAndRecruiterOrderByIdDesc(
                tenantId,
                "recruiter1"
        )).thenReturn(List.of(c1, c2));

        List<Candidate> result =
                candidateService.listByRecruiter(tenantId, "recruiter1");

        assertThat(result).containsExactly(c1, c2);

        verify(candidateRepository)
                .findAllByTenantIdAndRecruiterOrderByIdDesc(
                        tenantId,
                        "recruiter1"
                );
    }

    // ---------------------------------------------------------
    // TRANSFER
    // ---------------------------------------------------------

    @Test
    void shouldTransferSelectedCandidates() {

        when(candidateRepository.countByTenantIdAndRecruiter(
                tenantId,
                "RecruiterA"
        )).thenReturn(5L);

        when(candidateRepository.transferRecruiter(
                tenantId,
                "RecruiterA",
                "RecruiterB",
                List.of(1, 2)
        )).thenReturn(2);

        Map<String, Object> result = candidateService.transfer(
                tenantId,
                "RecruiterA",
                "RecruiterB",
                List.of(1, 2)
        );

        assertThat(result.get("affected")).isEqualTo(2);
        assertThat(result.get("from")).isEqualTo("RecruiterA");
        assertThat(result.get("to")).isEqualTo("RecruiterB");

        verify(candidateRepository)
                .transferRecruiter(
                        tenantId,
                        "RecruiterA",
                        "RecruiterB",
                        List.of(1, 2)
                );
    }

    @Test
    void shouldTransferAllCandidatesWhenIdsAreNull() {

        when(candidateRepository.countByTenantIdAndRecruiter(
                tenantId,
                "RecruiterA"
        )).thenReturn(5L);

        when(candidateRepository.transferAllRecruiter(
                tenantId,
                "RecruiterA",
                "RecruiterB"
        )).thenReturn(5);

        Map<String, Object> result = candidateService.transfer(
                tenantId,
                "RecruiterA",
                "RecruiterB",
                null
        );

        assertThat(result.get("affected")).isEqualTo(5);

        verify(candidateRepository)
                .transferAllRecruiter(
                        tenantId,
                        "RecruiterA",
                        "RecruiterB"
                );
    }

    @Test
    void shouldRejectTransferWhenSourceRecruiterHasNoCandidates() {

        when(candidateRepository.countByTenantIdAndRecruiter(
                tenantId,
                "EmptyRecruiter"
        )).thenReturn(0L);

        assertThatThrownBy(() ->
                candidateService.transfer(
                        tenantId,
                        "EmptyRecruiter",
                        "TargetRecruiter",
                        null
                )
        )
                .isInstanceOf(NoCandidatesToTransferException.class)
                .isNotInstanceOf(IllegalArgumentException.class)
                .hasMessage("No candidates found for recruiter: EmptyRecruiter");
    }

    @Test
    void shouldRejectTransferWhenNoSelectedIdBelongsToTheSourceRecruiter() {

        when(candidateRepository.countByTenantIdAndRecruiter(
                tenantId,
                "RecruiterA"
        )).thenReturn(5L);

        // The update is guarded by recruiter = source, so ids owned by anyone
        // else (or by no one) update 0 rows.
        when(candidateRepository.transferRecruiter(
                tenantId,
                "RecruiterA",
                "RecruiterB",
                List.of(98, 99)
        )).thenReturn(0);

        assertThatThrownBy(() ->
                candidateService.transfer(
                        tenantId,
                        "RecruiterA",
                        "RecruiterB",
                        List.of(98, 99)
                )
        )
                .isInstanceOf(NoCandidatesToTransferException.class)
                .hasMessage("None of the selected candidates belong to recruiter: RecruiterA");
    }

    @Test
    void shouldMoveNothingWhenIdsAreAnEmptyList() {

        when(candidateRepository.countByTenantIdAndRecruiter(
                tenantId,
                "RecruiterA"
        )).thenReturn(5L);

        Map<String, Object> result = candidateService.transfer(
                tenantId,
                "RecruiterA",
                "RecruiterB",
                List.of()
        );

        assertThat(result.get("affected")).isEqualTo(0);
        verify(candidateRepository, never()).transferRecruiter(any(), any(), any(), any());
        verify(candidateRepository, never()).transferAllRecruiter(any(), any(), any());
    }

    @Test
    void shouldRejectTransferToSameRecruiter() {

        assertThatThrownBy(() ->
                candidateService.transfer(
                        tenantId,
                        "SameRecruiter",
                        "SameRecruiter",
                        null
                )
        )
                .isInstanceOf(InvalidRecruiterTransferException.class)
                .hasMessage("Source and target recruiters must be different");
    }

    @Test
    void shouldTransferSingleCandidateSuccessfully() {
        Candidate existing = new Candidate();
        existing.setId(10);
        existing.setTenantId(tenantId);
        existing.setRecruiter("OldRecruiter");

        when(candidateRepository.findByIdAndTenantId(10, tenantId))
                .thenReturn(Optional.of(existing));
        when(candidateRepository.save(any(Candidate.class)))
                .thenAnswer(i -> i.getArgument(0));

        Candidate updated = candidateService.transferSingle(10, "NewRecruiter", tenantId);

        assertThat(updated.getRecruiter()).isEqualTo("NewRecruiter");
        verify(candidateRepository).save(existing);
        verify(eventPublisher).publishEvent(any(CandidateTransferredEvent.class));
    }

    @Test
    void shouldRejectTransferSingleToSameRecruiter() {
        Candidate existing = new Candidate();
        existing.setId(10);
        existing.setTenantId(tenantId);
        existing.setRecruiter("SameRecruiter");

        when(candidateRepository.findByIdAndTenantId(10, tenantId))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> candidateService.transferSingle(10, "SameRecruiter", tenantId))
                .isInstanceOf(com.handigital.talenthiring.candidateservice.exception.InvalidRecruiterTransferException.class)
                .hasMessage("Source and target recruiters must be different");
    }

    @Test
    void shouldRejectTransferSingleWhenTargetRecruiterIsBlank() {
        assertThatThrownBy(() -> candidateService.transferSingle(10, "  ", tenantId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Target recruiter is required");
    }

    @Test
    void shouldTransferZeroWhenExplicitIdsAreEmpty() {

        when(candidateRepository.countByTenantIdAndRecruiter(
                tenantId,
                "RecruiterA"
        )).thenReturn(3L);

        Map<String, Object> result = candidateService.transfer(
                tenantId,
                "RecruiterA",
                "RecruiterB",
                List.of()
        );

        assertThat(result.get("affected")).isEqualTo(0);

        verify(candidateRepository, never())
                .transferRecruiter(any(), any(), any(), any());
    }

    // ---------------------------------------------------------
    // RESUME
    // ---------------------------------------------------------

    @Test
    void shouldReturnPdfResume() {

        byte[] pdfBytes = "%PDF-1.7\nsample pdf content".getBytes();

        Candidate candidate = new Candidate();
        candidate.setId(1);
        candidate.setName("John Doe");
        candidate.setResume(pdfBytes);

        when(candidateRepository.findByIdAndTenantId(1, tenantId))
                .thenReturn(Optional.of(candidate));

        CandidateService.ResumeDownloadData result =
                candidateService.getResume(1, tenantId, null);

        assertThat(result.mediaType()).isEqualTo("application/pdf");
        assertThat(result.extension()).isEqualTo("pdf");
        assertThat(result.filename()).isEqualTo("John_Doe_resume");
        assertThat(result.data()).isEqualTo(pdfBytes);
    }

    @Test
    void shouldRejectResumeWhenCandidateDoesNotExist() {

        when(candidateRepository.findByIdAndTenantId(999, tenantId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                candidateService.getResume(999, tenantId, null)
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Candidate not found: 999");
    }

    @Test
    void shouldRejectWhenCandidateHasNoResume() {

        Candidate candidate = new Candidate();
        candidate.setId(1);
        candidate.setResume(null);

        when(candidateRepository.findByIdAndTenantId(1, tenantId))
                .thenReturn(Optional.of(candidate));

        assertThatThrownBy(() ->
                candidateService.getResume(1, tenantId, null)
        )
                .isInstanceOf(ResumeNotFoundException.class)
                .hasMessage("Resume not found for candidate: 1");
    }

    @Test
    void shouldDetectDocxResume() throws Exception {

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zos.write("<Types/>".getBytes());
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("word/document.xml"));
            zos.write("<document/>".getBytes());
            zos.closeEntry();
        }

        byte[] docxBytes = baos.toByteArray();

        Candidate candidate = new Candidate();
        candidate.setId(2);
        candidate.setName("Jane Doe");
        candidate.setResume(docxBytes);

        when(candidateRepository.findByIdAndTenantId(2, tenantId))
                .thenReturn(Optional.of(candidate));

        CandidateService.ResumeDownloadData result =
                candidateService.getResume(2, tenantId, null);

        assertThat(result.mediaType())
                .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        assertThat(result.extension()).isEqualTo("docx");
    }

    // ---------------------------------------------------------
    // CREATION TIMESTAMPS & TENANT ISOLATION
    // ---------------------------------------------------------

    @Test
    void shouldInitializeNewCandidateWithCreationTimestamp() {

        Candidate candidate = new Candidate();
        candidate.setTenantId(tenantId);
        candidate.setEmail("new@example.com");

        when(candidateRepository.existsByTenantIdAndEmail(
                tenantId,
                "new@example.com"
        )).thenReturn(false);

        when(candidateRepository.save(candidate))
                .thenReturn(candidate);

        Candidate result = candidateService.create(candidate, null, null);

        assertThat(result).isSameAs(candidate);
        assertThat(candidate.getDateCreated()).isEqualTo(LocalDate.now());
        assertThat(candidate.getTimeCreated()).isNotNull();

        verify(candidateRepository)
                .existsByTenantIdAndEmail(tenantId, "new@example.com");
        verify(candidateRepository).save(candidate);
    }

    @Test
    void shouldRejectDuplicateCandidateEmailWithinTenant() {

        Candidate candidate = new Candidate();
        candidate.setTenantId(tenantId);
        candidate.setEmail("duplicate@example.com");

        when(candidateRepository.existsByTenantIdAndEmail(
                tenantId,
                "duplicate@example.com"
        )).thenReturn(true);

        assertThatThrownBy(() ->
                candidateService.create(candidate, null, null)
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Candidate already exists with email: duplicate@example.com");

        verify(candidateRepository, never()).save(any());
    }

    @Test
    void shouldRejectCreateWithNullOrBlankEmail() {
        Candidate candidateWithNull = new Candidate();
        candidateWithNull.setTenantId(tenantId);
        candidateWithNull.setEmail(null);

        assertThatThrownBy(() -> candidateService.create(candidateWithNull, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Email is required");

        Candidate candidateWithBlank = new Candidate();
        candidateWithBlank.setTenantId(tenantId);
        candidateWithBlank.setEmail("   ");

        assertThatThrownBy(() -> candidateService.create(candidateWithBlank, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Email is required");

        verify(candidateRepository, never()).save(any());
    }

    @Test
    void shouldNormalizeEmailOnCreate() {
        Candidate candidate = new Candidate();
        candidate.setTenantId(tenantId);
        candidate.setEmail("  Person@Example.COM  ");

        when(candidateRepository.existsByTenantIdAndEmail(tenantId, "person@example.com"))
                .thenReturn(false);
        when(candidateRepository.save(candidate))
                .thenReturn(candidate);

        Candidate result = candidateService.create(candidate, null, null);

        assertThat(result.getEmail()).isEqualTo("person@example.com");
        verify(candidateRepository).existsByTenantIdAndEmail(tenantId, "person@example.com");
        verify(candidateRepository).save(candidate);
        verify(candidateRepository).flush();
    }

    @Test
    void shouldAllowCreateCandidateWithSameEmailInDifferentTenant() {
        Candidate candidateTenantB = new Candidate();
        candidateTenantB.setTenantId("tenant-b");
        candidateTenantB.setEmail("duplicate@example.com");

        when(candidateRepository.existsByTenantIdAndEmail("tenant-b", "duplicate@example.com"))
                .thenReturn(false);
        when(candidateRepository.save(candidateTenantB))
                .thenReturn(candidateTenantB);

        Candidate result = candidateService.create(candidateTenantB, null, null);

        assertThat(result.getTenantId()).isEqualTo("tenant-b");
        assertThat(result.getEmail()).isEqualTo("duplicate@example.com");
        verify(candidateRepository).existsByTenantIdAndEmail("tenant-b", "duplicate@example.com");
    }

    @Test
    void shouldAllowCandidateSelfUpdateWithSameEmail() {
        Candidate existing = new Candidate();
        existing.setId(100);
        existing.setTenantId(tenantId);
        existing.setEmail("person@example.com");

        Candidate incoming = new Candidate();
        incoming.setId(100);
        incoming.setEmail("person@example.com");

        when(candidateRepository.findByIdAndTenantId(100, tenantId))
                .thenReturn(Optional.of(existing));
        when(candidateRepository.existsByTenantIdAndEmailAndIdNot(tenantId, "person@example.com", 100))
                .thenReturn(false);
        when(candidateRepository.save(incoming))
                .thenReturn(incoming);

        Candidate updated = candidateService.update(incoming, tenantId, null, null);

        assertThat(updated.getEmail()).isEqualTo("person@example.com");
        verify(candidateRepository).existsByTenantIdAndEmailAndIdNot(tenantId, "person@example.com", 100);
        verify(candidateRepository).save(incoming);
        verify(candidateRepository).flush();
    }

    @Test
    void shouldAllowCandidateSelfUpdateWithNormalizedEmail() {
        Candidate existing = new Candidate();
        existing.setId(100);
        existing.setTenantId(tenantId);
        existing.setEmail("person@example.com");

        Candidate incoming = new Candidate();
        incoming.setId(100);
        incoming.setEmail("  Person@Example.COM  ");

        when(candidateRepository.findByIdAndTenantId(100, tenantId))
                .thenReturn(Optional.of(existing));
        when(candidateRepository.existsByTenantIdAndEmailAndIdNot(tenantId, "person@example.com", 100))
                .thenReturn(false);
        when(candidateRepository.save(incoming))
                .thenReturn(incoming);

        Candidate updated = candidateService.update(incoming, tenantId, null, null);

        assertThat(updated.getEmail()).isEqualTo("person@example.com");
        verify(candidateRepository).existsByTenantIdAndEmailAndIdNot(tenantId, "person@example.com", 100);
    }

    @Test
    void shouldRejectCandidateUpdateCollidingWithAnotherCandidateEmail() {
        Candidate existing101 = new Candidate();
        existing101.setId(101);
        existing101.setTenantId(tenantId);
        existing101.setEmail("existing101@example.com");

        Candidate incoming = new Candidate();
        incoming.setId(101);
        incoming.setEmail("  Person@Example.COM  ");

        when(candidateRepository.findByIdAndTenantId(101, tenantId))
                .thenReturn(Optional.of(existing101));
        when(candidateRepository.existsByTenantIdAndEmailAndIdNot(tenantId, "person@example.com", 101))
                .thenReturn(true);

        assertThatThrownBy(() -> candidateService.update(incoming, tenantId, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Candidate already exists with email: person@example.com");

        verify(candidateRepository, never()).save(any());
    }

    @Test
    void shouldHandleDataIntegrityViolationOnCreateRaceCondition() {
        Candidate candidate = new Candidate();
        candidate.setTenantId(tenantId);
        candidate.setEmail("racing@example.com");

        when(candidateRepository.existsByTenantIdAndEmail(tenantId, "racing@example.com"))
                .thenReturn(false);
        when(candidateRepository.save(candidate))
                .thenReturn(candidate);
        doThrow(new org.springframework.dao.DataIntegrityViolationException("duplicate key value violates unique constraint"))
                .when(candidateRepository).flush();

        assertThatThrownBy(() -> candidateService.create(candidate, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Candidate already exists with email: racing@example.com")
                .hasCauseInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void shouldHandleDataIntegrityViolationOnUpdateRaceCondition() {
        Candidate existing = new Candidate();
        existing.setId(100);
        existing.setTenantId(tenantId);
        existing.setEmail("old@example.com");

        Candidate incoming = new Candidate();
        incoming.setId(100);
        incoming.setEmail("new@example.com");

        when(candidateRepository.findByIdAndTenantId(100, tenantId))
                .thenReturn(Optional.of(existing));
        when(candidateRepository.existsByTenantIdAndEmailAndIdNot(tenantId, "new@example.com", 100))
                .thenReturn(false);
        when(candidateRepository.save(incoming))
                .thenReturn(incoming);
        doThrow(new org.springframework.dao.DataIntegrityViolationException("duplicate key value violates unique constraint"))
                .when(candidateRepository).flush();

        assertThatThrownBy(() -> candidateService.update(incoming, tenantId, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Candidate already exists with email: new@example.com")
                .hasCauseInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void shouldNormalizeEmailInGetByEmail() {
        Candidate candidate = new Candidate();
        candidate.setEmail("person@example.com");

        when(candidateRepository.findFirstByTenantIdAndEmail(tenantId, "person@example.com"))
                .thenReturn(Optional.of(candidate));

        Candidate found = candidateService.getByEmail("  Person@Example.COM  ", tenantId);

        assertThat(found).isSameAs(candidate);
        verify(candidateRepository).findFirstByTenantIdAndEmail(tenantId, "person@example.com");
    }

    @Test
    void shouldPreserveExistingTenantWhenUpdatingCandidate() {

        Candidate existing = new Candidate();
        existing.setId(10);
        existing.setTenantId(tenantId);
        existing.setDateCreated(LocalDate.of(2026, 1, 1));

        Candidate incoming = new Candidate();
        incoming.setId(10);
        incoming.setTenantId("different-tenant");

        when(candidateRepository.findByIdAndTenantId(10, tenantId))
                .thenReturn(Optional.of(existing));

        when(candidateRepository.save(incoming))
                .thenReturn(incoming);

        Candidate updated = candidateService.update(incoming, tenantId, null, null);

        assertThat(updated.getTenantId()).isEqualTo(tenantId);
        assertThat(updated.getDateCreated()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(updated.getDataUpdatedDate()).isEqualTo(LocalDate.now());
    }

    @Test
    void bulkShouldProcessDuplicateIdsOnlyOnce() {

        Candidate candidate = new Candidate();
        candidate.setId(1);

        when(candidateRepository.findAllByTenantIdAndIdIn(
                tenantId,
                List.of(1)
        )).thenReturn(List.of(candidate));

        Map<String, Object> result = candidateService.bulk(
                tenantId,
                "assign",
                List.of(1, 1, 1),
                "recruiter1"
        );

        assertThat(result.get("affected")).isEqualTo(1);
        verify(candidateRepository, times(1)).save(candidate);
    }

    @Test
    void bulkShouldUseTenantScopedCandidateLookup() {

        when(candidateRepository.findAllByTenantIdAndIdIn(
                "tenant-xyz",
                List.of(10, 20)
        )).thenReturn(List.of());

        candidateService.bulk(
                "tenant-xyz",
                "assign",
                List.of(10, 20),
                "recruiter1"
        );

        verify(candidateRepository)
                .findAllByTenantIdAndIdIn("tenant-xyz", List.of(10, 20));
    }

    @Test
    void shouldReturnZeroWhenCandidateIdsAreEmptyForRecruiterTransfer() {

        int affected = candidateService.transferRecruiter(
                tenantId,
                "recruiterA",
                "recruiterB",
                List.of()
        );

        assertThat(affected).isEqualTo(0);
        verifyNoInteractions(candidateRepository);
    }

    @Test
    void shouldRejectMissingSourceRecruiter() {

        assertThatThrownBy(() ->
                candidateService.transferRecruiter(
                        tenantId,
                        "",
                        "recruiterB",
                        List.of(1)
                )
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Source recruiter is required");
    }

    @Test
    void shouldRejectMissingTargetRecruiter() {

        assertThatThrownBy(() ->
                candidateService.transferRecruiter(
                        tenantId,
                        "recruiterA",
                        null,
                        List.of(1)
                )
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Target recruiter is required");
    }

    @Test
    void shouldRejectSameSourceAndTargetRecruiter() {

        assertThatThrownBy(() ->
                candidateService.transferRecruiter(
                        tenantId,
                        "recruiterA",
                        "recruiterA",
                        List.of(1)
                )
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Source and target recruiters must be different");
    }

    @Test
    void shouldTransferRecruiterUsingTenantScopedRepositoryOperation() {

        when(candidateRepository.transferRecruiter(
                "tenant-99",
                "fromR",
                "toR",
                List.of(1, 2)
        )).thenReturn(2);

        int affected = candidateService.transferRecruiter(
                "tenant-99",
                "fromR",
                "toR",
                List.of(1, 2)
        );

        assertThat(affected).isEqualTo(2);
        verify(candidateRepository)
                .transferRecruiter("tenant-99", "fromR", "toR", List.of(1, 2));
    }

    // ---------------------------------------------------------
    // DELETE CANDIDATE & RESUME CLEANUP TESTS
    // ---------------------------------------------------------

    @Test
    void delete_candidateWithResume_archivesMetadataWithoutResumeBlobAndDeletesCandidateRowAndPublishesEvent() {
        Candidate candidate = new Candidate();
        candidate.setId(42);
        candidate.setTenantId(tenantId);
        candidate.setName("Alice");
        candidate.setEmail("alice@example.com");
        candidate.setClient("Client-A");
        candidate.setProfile("Java Developer");
        candidate.setResume("secret-resume-binary-data".getBytes());
        candidate.setResumePresent(true);

        when(candidateRepository.findByIdAndTenantId(42, tenantId))
                .thenReturn(Optional.of(candidate));

        candidateService.delete(42, tenantId, "manager1", null);

        // Verify metadata archived to DeletedCandidate (without resume bytes)
        ArgumentCaptor<DeletedCandidate> deletedCaptor = ArgumentCaptor.forClass(DeletedCandidate.class);
        verify(deletedCandidateRepository).save(deletedCaptor.capture());
        DeletedCandidate archived = deletedCaptor.getValue();
        assertThat(archived.getTenantId()).isEqualTo(tenantId);
        assertThat(archived.getUsername()).isEqualTo("manager1");
        assertThat(archived.getCandidateName()).isEqualTo("Alice");
        assertThat(archived.getCandidateEmail()).isEqualTo("alice@example.com");
        assertThat(archived.getClient()).isEqualTo("Client-A");
        assertThat(archived.getProfile()).isEqualTo("Java Developer");
        assertThat(archived.getStatus()).isEqualTo("DELETED");

        // Verify candidate row is deleted from PostgreSQL (which atomically drops the resume bytea)
        verify(candidateRepository).delete(candidate);

        // Verify CandidateDeletedEvent is published with ID, tenant, email, actorUsername (and no resume bytes!)
        ArgumentCaptor<CandidateDeletedEvent> eventCaptor = ArgumentCaptor.forClass(CandidateDeletedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        CandidateDeletedEvent event = eventCaptor.getValue();
        assertThat(event.candidateId()).isEqualTo(42);
        assertThat(event.tenantId()).isEqualTo(tenantId);
        assertThat(event.email()).isEqualTo("alice@example.com");
        assertThat(event.actorUsername()).isEqualTo("manager1");
    }

    @Test
    void delete_candidateWithoutResume_archivesMetadataAndDeletesCandidateRow() {
        Candidate candidate = new Candidate();
        candidate.setId(43);
        candidate.setTenantId(tenantId);
        candidate.setName("Bob");
        candidate.setEmail("bob@example.com");
        candidate.setClient("Client-B");
        candidate.setProfile("DevOps Engineer");
        candidate.setResume(null);
        candidate.setResumePresent(false);

        when(candidateRepository.findByIdAndTenantId(43, tenantId))
                .thenReturn(Optional.of(candidate));

        candidateService.delete(43, tenantId, "manager2", null);

        verify(deletedCandidateRepository).save(any(DeletedCandidate.class));
        verify(candidateRepository).delete(candidate);
        verify(eventPublisher).publishEvent(any(CandidateDeletedEvent.class));
    }

    @Test
    void delete_candidateWithMissingArchivableFields_deletesRowWithoutArchiving() {
        Candidate candidate = new Candidate();
        candidate.setId(44);
        candidate.setTenantId(tenantId);
        candidate.setName(null); // Missing required archivable field
        candidate.setEmail("noname@example.com");
        candidate.setClient("Client-C");
        candidate.setProfile("Tester");

        when(candidateRepository.findByIdAndTenantId(44, tenantId))
                .thenReturn(Optional.of(candidate));

        candidateService.delete(44, tenantId, "manager1", null);

        // Non-archivable candidate should skip DeletedCandidate creation
        verify(deletedCandidateRepository, never()).save(any());
        // But candidate row MUST still be deleted
        verify(candidateRepository).delete(candidate);
        verify(eventPublisher).publishEvent(any(CandidateDeletedEvent.class));
    }

    @Test
    void delete_crossTenantOrNotFound_throwsCandidateNotFoundException() {
        when(candidateRepository.findByIdAndTenantId(999, tenantId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> candidateService.delete(999, tenantId, "manager1", null))
                .isInstanceOf(CandidateNotFoundException.class)
                .hasMessage("Candidate not found: 999");

        verify(candidateRepository, never()).delete(any());
        verify(deletedCandidateRepository, never()).save(any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    // ---------------------------------------------------------
    // GET RESUME TESTS
    // ---------------------------------------------------------

    @Test
    void getResume_validPdfResume_returnsResumeDownloadData() {
        Candidate candidate = new Candidate();
        candidate.setId(10);
        candidate.setTenantId(tenantId);
        candidate.setName("John Doe");
        // PDF header magic bytes %PDF-
        byte[] pdfBytes = new byte[]{'%', 'P', 'D', 'F', '-', '1', '.', '4'};
        candidate.setResume(pdfBytes);
        candidate.setResumePresent(true);

        when(candidateRepository.findByIdAndTenantId(10, tenantId))
                .thenReturn(Optional.of(candidate));

        CandidateService.ResumeDownloadData result = candidateService.getResume(10, tenantId, null);

        assertThat(result).isNotNull();
        assertThat(result.data()).isEqualTo(pdfBytes);
        assertThat(result.mediaType()).isEqualTo("application/pdf");
        assertThat(result.extension()).isEqualTo("pdf");
        assertThat(result.filename()).isEqualTo("John_Doe_resume");
    }

    @Test
    void getResume_candidateHasNoResume_throwsResumeNotFoundException() {
        Candidate candidate = new Candidate();
        candidate.setId(11);
        candidate.setTenantId(tenantId);
        candidate.setName("Jane Doe");
        candidate.setResume(null);

        when(candidateRepository.findByIdAndTenantId(11, tenantId))
                .thenReturn(Optional.of(candidate));

        assertThatThrownBy(() -> candidateService.getResume(11, tenantId, null))
                .isInstanceOf(ResumeNotFoundException.class)
                .hasMessage("Resume not found for candidate: 11");
    }

    @Test
    void getResume_crossTenantOrNotFound_throwsCandidateNotFoundException() {
        when(candidateRepository.findByIdAndTenantId(999, tenantId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> candidateService.getResume(999, tenantId, null))
                .isInstanceOf(CandidateNotFoundException.class)
                .hasMessage("Candidate not found: 999");
    }

    // ---------------------------------------------------------
    // RESUME REPLACEMENT ON UPDATE
    // ---------------------------------------------------------

    @Test
    void update_replaceResume_storesNewResumeBytesAndPublishesUpdatedEvent() {
        Candidate existing = new Candidate();
        existing.setId(20);
        existing.setTenantId(tenantId);
        existing.setName("Bob");
        existing.setEmail("bob@example.com");
        existing.setResume("old-resume-data".getBytes());
        existing.setResumePresent(true);

        Candidate incoming = new Candidate();
        incoming.setId(20);
        incoming.setTenantId(tenantId);
        incoming.setName("Bob Updated");
        incoming.setEmail("bob@example.com");
        incoming.setResume("new-resume-data".getBytes());
        incoming.setResumePresent(true);

        when(candidateRepository.findByIdAndTenantId(20, tenantId))
                .thenReturn(Optional.of(existing));
        when(candidateRepository.save(incoming))
                .thenReturn(incoming);

        Candidate updated = candidateService.update(incoming, tenantId, null, null);

        assertThat(updated.getResume()).isEqualTo("new-resume-data".getBytes());
        verify(candidateRepository).save(incoming);

        ArgumentCaptor<CandidateUpdatedEvent> eventCaptor = ArgumentCaptor.forClass(CandidateUpdatedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        CandidateUpdatedEvent event = eventCaptor.getValue();
        assertThat(event.candidateId()).isEqualTo(20);
        assertThat(event.tenantId()).isEqualTo(tenantId);
        assertThat(event.email()).isEqualTo("bob@example.com");
    }

    // ---------------------------------------------------------
    // BULK WITH MIXED TENANT CANDIDATE IDS
    // ---------------------------------------------------------

    @Test
    void bulk_mixedTenantIds_onlyUpdatesSameTenantCandidates() {
        Candidate candidateA = new Candidate();
        candidateA.setId(1);
        candidateA.setTenantId(tenantId);
        candidateA.setRecruiter("oldRecruiter");

        // IDs [1, 2]: candidate 1 belongs to tenant-a, candidate 2 belongs to tenant-b
        // Repository strictly scopes query to tenant-a, returning only candidate 1
        when(candidateRepository.findAllByTenantIdAndIdIn(tenantId, List.of(1, 2)))
                .thenReturn(List.of(candidateA));

        Map<String, Object> result = candidateService.bulk(
                tenantId,
                "assign",
                List.of(1, 2),
                "newRecruiter"
        );

        assertThat(result.get("affected")).isEqualTo(1);
        assertThat(candidateA.getRecruiter()).isEqualTo("newRecruiter");
        verify(candidateRepository, times(1)).save(candidateA);
        // Candidate 2 is not returned and never saved
    }

    // ---------------------------------------------------------
    // CANDIDATE -> DOCUMENT SERVICE: UPLOAD ON CREATE
    // ---------------------------------------------------------

    @Test
    void create_withResume_uploadsToDocumentServiceUsingTheRealPersistedCandidateIdAsOwnerId() {
        Candidate candidate = new Candidate();
        candidate.setTenantId(tenantId);
        candidate.setName("Alice Resume");
        candidate.setEmail("alice.resume@example.com");
        candidate.setMobile("1234567890");
        candidate.setClient("client");

        // save() assigns a real, DB-generated ID — mimics IDENTITY generation.
        doAnswer(invocation -> {
            Candidate arg = invocation.getArgument(0);
            arg.setId(50);
            return arg;
        }).when(candidateRepository).save(candidate);

        UUID documentId = UUID.randomUUID();
        when(documentServiceClient.uploadDocument(eq("50"), any(), any(), any(), eq("Bearer test-token")))
                .thenReturn(new DocumentClientResponse(documentId, "Alice_Resume_resume.pdf", "application/pdf", 5L, "checksum"));

        String base64Resume = Base64.getEncoder().encodeToString(
                new byte[]{'%', 'P', 'D', 'F', '-'}
        );

        Candidate result = candidateService.create(candidate, base64Resume, "Bearer test-token");

        assertThat(result.getResumeDocumentId()).isEqualTo(documentId);
        assertThat(result.getResumePresent()).isTrue();
        assertThat(result.getResume()).isNull();

        ArgumentCaptor<String> ownerIdCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> contentTypeCaptor = ArgumentCaptor.forClass(String.class);
        verify(documentServiceClient).uploadDocument(
                ownerIdCaptor.capture(), any(), contentTypeCaptor.capture(), any(), eq("Bearer test-token")
        );
        assertThat(ownerIdCaptor.getValue()).isEqualTo("50");
        assertThat(contentTypeCaptor.getValue()).isEqualTo("application/pdf");
    }

    @Test
    void create_resumeIsNotValidBase64_throwsBeforeTouchingRepositoryOrDocumentService() {
        Candidate candidate = new Candidate();
        candidate.setTenantId(tenantId);
        candidate.setName("Bad Base64");
        candidate.setEmail("bad.base64@example.com");
        candidate.setMobile("1234567890");
        candidate.setClient("client");

        assertThatThrownBy(() -> candidateService.create(candidate, "not-valid-base64!!!", "Bearer t"))
                .isInstanceOf(IllegalArgumentException.class);

        verify(candidateRepository, never()).save(any());
        verifyNoInteractions(documentServiceClient);
    }

    @Test
    void create_documentServiceUnavailable_rollsBackAndLeavesNoOrphanCandidate() {
        Candidate candidate = new Candidate();
        candidate.setTenantId(tenantId);
        candidate.setName("Doc Down");
        candidate.setEmail("doc.down@example.com");
        candidate.setMobile("1234567890");
        candidate.setClient("client");

        doAnswer(invocation -> {
            Candidate arg = invocation.getArgument(0);
            arg.setId(51);
            return arg;
        }).when(candidateRepository).save(candidate);

        when(documentServiceClient.uploadDocument(any(), any(), any(), any(), any()))
                .thenThrow(new ExternalServiceException("document-service is unavailable"));

        String base64Resume = Base64.getEncoder().encodeToString("resume bytes".getBytes());

        assertThatThrownBy(() -> candidateService.create(candidate, base64Resume, "Bearer t"))
                .isInstanceOf(ExternalServiceException.class);

        // The insert did happen against the mocked repository (this is a unit
        // test, not a transactional boundary) — but in a real @Transactional
        // call, Spring's AOP proxy rolls back that same insert when this
        // exception propagates, so no candidate row is ever actually
        // committed. This test only confirms the exception propagates
        // instead of being swallowed, which is what makes that rollback
        // possible.
        verify(candidateRepository, times(1)).save(candidate);
    }

    @Test
    void create_resumeExceedsSizeLimit_throwsResumeSizeLimitExceededException() {
        Candidate candidate = new Candidate();
        candidate.setTenantId(tenantId);
        candidate.setName("Too Big");
        candidate.setEmail("too.big@example.com");
        candidate.setMobile("1234567890");
        candidate.setClient("client");

        byte[] tooLarge = new byte[10 * 1024 * 1024 + 1];
        String base64Resume = Base64.getEncoder().encodeToString(tooLarge);

        assertThatThrownBy(() -> candidateService.create(candidate, base64Resume, "Bearer t"))
                .isInstanceOf(ResumeSizeLimitExceededException.class);

        verify(candidateRepository, never()).save(any());
        verifyNoInteractions(documentServiceClient);
    }

    // ---------------------------------------------------------
    // CANDIDATE -> DOCUMENT SERVICE: DOWNLOAD
    // ---------------------------------------------------------

    @Test
    void getResume_withResumeDocumentId_downloadsFromDocumentServiceInsteadOfLegacyBytea() {
        Candidate candidate = new Candidate();
        candidate.setId(60);
        candidate.setTenantId(tenantId);
        candidate.setName("Doc Path");
        UUID documentId = UUID.randomUUID();
        candidate.setResumeDocumentId(documentId);
        // A legacy BYTEA value is deliberately also present, to prove the
        // Document Service path takes priority and the legacy bytes are
        // never read once resumeDocumentId is set.
        candidate.setResume("stale-legacy-bytes".getBytes());

        when(candidateRepository.findByIdAndTenantId(60, tenantId))
                .thenReturn(Optional.of(candidate));

        byte[] realBytes = "real document-service bytes".getBytes();
        when(documentServiceClient.downloadDocument(documentId, "Bearer t"))
                .thenReturn(new DownloadedDocument(realBytes, "resume.pdf", "application/pdf", (long) realBytes.length));

        CandidateService.ResumeDownloadData result = candidateService.getResume(60, tenantId, "Bearer t");

        assertThat(result.data()).isEqualTo(realBytes);
        assertThat(result.filename()).isEqualTo("resume");
        assertThat(result.extension()).isEqualTo("pdf");
        assertThat(result.mediaType()).isEqualTo("application/pdf");
    }

    @Test
    void getResume_documentServiceUnavailable_propagatesExternalServiceException() {
        Candidate candidate = new Candidate();
        candidate.setId(61);
        candidate.setTenantId(tenantId);
        UUID documentId = UUID.randomUUID();
        candidate.setResumeDocumentId(documentId);

        when(candidateRepository.findByIdAndTenantId(61, tenantId))
                .thenReturn(Optional.of(candidate));
        when(documentServiceClient.downloadDocument(documentId, "Bearer t"))
                .thenThrow(new ExternalServiceException("document-service is unavailable"));

        assertThatThrownBy(() -> candidateService.getResume(61, tenantId, "Bearer t"))
                .isInstanceOf(ExternalServiceException.class);
    }

    @Test
    void getResume_wrongTenant_throwsCandidateNotFoundBeforeEverCallingDocumentService() {
        when(candidateRepository.findByIdAndTenantId(62, "tenant-b"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> candidateService.getResume(62, "tenant-b", "Bearer t"))
                .isInstanceOf(CandidateNotFoundException.class);

        verifyNoInteractions(documentServiceClient);
    }

    // ---------------------------------------------------------
    // CANDIDATE -> DOCUMENT SERVICE: REPLACE ON UPDATE
    // ---------------------------------------------------------

    @Test
    void update_withNewResume_uploadsNewDocumentThenDeletesThePreviousOneOnlyAfterSaveSucceeds() {
        UUID oldDocumentId = UUID.randomUUID();
        UUID newDocumentId = UUID.randomUUID();

        Candidate existing = new Candidate();
        existing.setId(70);
        existing.setTenantId(tenantId);
        existing.setName("Replace Me");
        existing.setEmail("replace@example.com");
        existing.setResumeDocumentId(oldDocumentId);
        existing.setResumePresent(true);

        Candidate incoming = new Candidate();
        incoming.setId(70);
        incoming.setTenantId(tenantId);
        incoming.setName("Replace Me");
        incoming.setEmail("replace@example.com");
        incoming.setResumeDocumentId(oldDocumentId);
        incoming.setResumePresent(true);

        when(candidateRepository.findByIdAndTenantId(70, tenantId))
                .thenReturn(Optional.of(existing));
        when(documentServiceClient.uploadDocument(eq("70"), any(), any(), any(), eq("Bearer t")))
                .thenReturn(new DocumentClientResponse(newDocumentId, "new.pdf", "application/pdf", 3L, "checksum"));
        when(candidateRepository.save(incoming)).thenReturn(incoming);

        String base64Resume = Base64.getEncoder().encodeToString(new byte[]{'%', 'P', 'D', 'F', '-'});

        Candidate updated = candidateService.update(incoming, tenantId, base64Resume, "Bearer t");

        assertThat(updated.getResumeDocumentId()).isEqualTo(newDocumentId);

        org.mockito.InOrder inOrder = inOrder(documentServiceClient, candidateRepository);
        inOrder.verify(documentServiceClient).uploadDocument(eq("70"), any(), any(), any(), eq("Bearer t"));
        inOrder.verify(candidateRepository).save(incoming);
        inOrder.verify(documentServiceClient).deleteDocument(oldDocumentId, "Bearer t");
    }

    @Test
    void update_deletingSupersededDocumentFails_doesNotFailTheUpdateItself() {
        UUID oldDocumentId = UUID.randomUUID();
        UUID newDocumentId = UUID.randomUUID();

        Candidate existing = new Candidate();
        existing.setId(71);
        existing.setTenantId(tenantId);
        existing.setEmail("e@example.com");
        existing.setResumeDocumentId(oldDocumentId);

        Candidate incoming = new Candidate();
        incoming.setId(71);
        incoming.setTenantId(tenantId);
        incoming.setEmail("e@example.com");
        incoming.setResumeDocumentId(oldDocumentId);

        when(candidateRepository.findByIdAndTenantId(71, tenantId))
                .thenReturn(Optional.of(existing));
        when(documentServiceClient.uploadDocument(any(), any(), any(), any(), any()))
                .thenReturn(new DocumentClientResponse(newDocumentId, "new.pdf", "application/pdf", 3L, "checksum"));
        when(candidateRepository.save(incoming)).thenReturn(incoming);
        doThrow(new ExternalServiceException("document-service down"))
                .when(documentServiceClient).deleteDocument(oldDocumentId, "Bearer t");

        String base64Resume = Base64.getEncoder().encodeToString(new byte[]{'%', 'P', 'D', 'F', '-'});

        Candidate updated = candidateService.update(incoming, tenantId, base64Resume, "Bearer t");

        assertThat(updated.getResumeDocumentId()).isEqualTo(newDocumentId);
    }

    // ---------------------------------------------------------
    // CANDIDATE -> DOCUMENT SERVICE: DELETE ON CANDIDATE DELETE
    // ---------------------------------------------------------

    @Test
    void delete_candidateHasResumeDocument_bestEffortDeletesItFromDocumentService() {
        UUID documentId = UUID.randomUUID();
        Candidate candidate = new Candidate();
        candidate.setId(80);
        candidate.setTenantId(tenantId);
        candidate.setName("Has Resume");
        candidate.setEmail("has.resume@example.com");
        candidate.setClient("c");
        candidate.setProfile("p");
        candidate.setResumeDocumentId(documentId);

        when(candidateRepository.findByIdAndTenantId(80, tenantId))
                .thenReturn(Optional.of(candidate));

        candidateService.delete(80, tenantId, "manager1", "Bearer t");

        verify(documentServiceClient).deleteDocument(documentId, "Bearer t");
        verify(candidateRepository).delete(candidate);
    }

    @Test
    void delete_documentServiceDeleteFails_stillDeletesCandidate() {
        UUID documentId = UUID.randomUUID();
        Candidate candidate = new Candidate();
        candidate.setId(81);
        candidate.setTenantId(tenantId);
        candidate.setResumeDocumentId(documentId);

        when(candidateRepository.findByIdAndTenantId(81, tenantId))
                .thenReturn(Optional.of(candidate));
        doThrow(new ExternalServiceException("down"))
                .when(documentServiceClient).deleteDocument(documentId, "Bearer t");

        candidateService.delete(81, tenantId, "manager1", "Bearer t");

        verify(candidateRepository).delete(candidate);
    }

    @Test
    void delete_candidateHasNoResumeDocument_neverCallsDocumentService() {
        Candidate candidate = new Candidate();
        candidate.setId(82);
        candidate.setTenantId(tenantId);

        when(candidateRepository.findByIdAndTenantId(82, tenantId))
                .thenReturn(Optional.of(candidate));

        candidateService.delete(82, tenantId, "manager1", "Bearer t");

        verifyNoInteractions(documentServiceClient);
    }
}