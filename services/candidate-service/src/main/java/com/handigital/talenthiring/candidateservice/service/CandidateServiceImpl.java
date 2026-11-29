package com.handigital.talenthiring.candidateservice.service;

import com.handigital.talenthiring.candidateservice.client.DocumentClientResponse;
import com.handigital.talenthiring.candidateservice.client.DocumentServiceClient;
import com.handigital.talenthiring.candidateservice.client.DownloadedDocument;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.entity.DeletedCandidate;
import com.handigital.talenthiring.candidateservice.event.CandidateCreatedEvent;
import com.handigital.talenthiring.candidateservice.event.CandidateDeletedEvent;
import com.handigital.talenthiring.candidateservice.event.CandidateTransferredEvent;
import com.handigital.talenthiring.candidateservice.event.CandidateUpdatedEvent;
import com.handigital.talenthiring.candidateservice.exception.CandidateNotFoundException;
import com.handigital.talenthiring.candidateservice.exception.DuplicateCandidateException;
import com.handigital.talenthiring.candidateservice.exception.InvalidRecruiterTransferException;
import com.handigital.talenthiring.candidateservice.exception.NoCandidatesToTransferException;
import com.handigital.talenthiring.candidateservice.exception.ResumeNotFoundException;
import com.handigital.talenthiring.candidateservice.exception.ResumeSizeLimitExceededException;
import com.handigital.talenthiring.candidateservice.repository.CandidateRepository;
import com.handigital.talenthiring.candidateservice.repository.DeletedCandidateRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

@Service
@Transactional(readOnly = true)
public class CandidateServiceImpl implements CandidateService {

    private static final Logger log = LoggerFactory.getLogger(CandidateServiceImpl.class);

    private final CandidateRepository candidateRepository;
    private final DeletedCandidateRepository deletedCandidateRepository;
    private final DocumentServiceClient documentServiceClient;
    private final ApplicationEventPublisher eventPublisher;

    public CandidateServiceImpl(
            CandidateRepository candidateRepository,
            DeletedCandidateRepository deletedCandidateRepository,
            DocumentServiceClient documentServiceClient,
            ApplicationEventPublisher eventPublisher
    ) {
        this.candidateRepository = candidateRepository;
        this.deletedCandidateRepository = deletedCandidateRepository;
        this.documentServiceClient = documentServiceClient;
        this.eventPublisher = eventPublisher;
    }

    @Override
    public Candidate getById(
            Integer candidateId,
            String tenantId
    ) {
        return candidateRepository
                .findByIdAndTenantId(candidateId, tenantId)
                .orElseThrow(() ->
                        new CandidateNotFoundException(
                                "Candidate not found: " + candidateId
                        )
                );
    }

    @Override
    public Page<Candidate> search(
            String tenantId,
            String q,
            String recruiter,
            String client,
            Collection<Integer> ids,
            Double experienceMin,
            Double experienceMax,
            boolean experienceMinExclusive,
            Pageable pageable
    ) {
        return candidateRepository.search(
                tenantId,
                q,
                recruiter,
                client,
                ids,
                experienceMin,
                experienceMax,
                experienceMinExclusive,
                pageable
        );
    }

    @Override
    public boolean exists(
            Integer candidateId,
            String tenantId
    ) {
        return candidateRepository.existsByIdAndTenantId(
                candidateId,
                tenantId
        );
    }

    @Override
    public Candidate getByEmail(
            String email,
            String tenantId
    ) {
        if (email == null || email.isBlank() || tenantId == null || tenantId.isBlank()) {
            return null;
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        return candidateRepository
                .findFirstByTenantIdAndEmail(tenantId, normalizedEmail)
                .orElse(null);
    }

    @Override
    @Transactional
    public Candidate create(
            Candidate candidate,
            String resumeBase64,
            String authorization
    ) {
        if (candidate == null) {
            throw new IllegalArgumentException(
                    "Candidate is required"
            );
        }

        String tenantId = candidate.getTenantId();
        String email = candidate.getEmail();

        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException(
                    "Tenant ID is required"
            );
        }

        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException(
                    "Email is required"
            );
        }

        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        candidate.setEmail(normalizedEmail);

        if (candidateRepository.existsByTenantIdAndEmail(
                tenantId,
                normalizedEmail
        )) {
            throw new DuplicateCandidateException(normalizedEmail);
        }

        /*
         * Decode/validate before persisting anything, so a malformed resume
         * fails fast without creating a candidate row at all.
         */
        boolean hasResume = resumeBase64 != null && !resumeBase64.isBlank();
        byte[] decodedResume = hasResume ? decodeAndValidateResume(resumeBase64) : null;

        candidate.setDateCreated(LocalDate.now());
        candidate.setTimeCreated(LocalTime.now());

        Candidate saved;
        try {
            saved = candidateRepository.save(candidate);
            candidateRepository.flush();
        } catch (DataIntegrityViolationException ex) {
            throw new DuplicateCandidateException(normalizedEmail, ex);
        }

        /*
         * The candidate now has a real, persisted ID — only now can Document
         * Service be given a real ownerId (never a fake "temp-UUID"). If this
         * upload throws, the surrounding @Transactional rolls back the insert
         * above too, so no orphan candidate row is left behind; Document
         * Service's own upload is itself compensating, so no orphan document
         * is left behind either.
         */
        if (hasResume) {
            attachResume(saved, decodedResume, authorization);
            saved = candidateRepository.save(saved);
            candidateRepository.flush();
        }

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new CandidateCreatedEvent(
                    saved.getId(),
                    saved.getTenantId(),
                    saved.getEmail(),
                    saved.getName(),
                    saved.getRecruiter()
            ));
        }

        return saved;
    }

    @Override
    @Transactional
    public Candidate update(
            Candidate candidate,
            String tenantId,
            String resumeBase64,
            String authorization
    ) {
        if (candidate == null || candidate.getId() == null) {
            throw new IllegalArgumentException(
                    "Candidate and ID are required"
            );
        }

        Candidate existing = getById(
                candidate.getId(),
                tenantId
        );

        String email = candidate.getEmail();
        String normalizedEmail;
        if (email == null || email.isBlank()) {
            normalizedEmail = existing.getEmail();
            candidate.setEmail(normalizedEmail);
        } else {
            normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
            candidate.setEmail(normalizedEmail);
            if (candidateRepository.existsByTenantIdAndEmailAndIdNot(
                    tenantId,
                    normalizedEmail,
                    candidate.getId()
            )) {
                throw new DuplicateCandidateException(normalizedEmail);
            }
        }

        /*
         * Tenant ownership and creation timestamps are server-controlled.
         */
        candidate.setTenantId(existing.getTenantId());
        candidate.setDateCreated(existing.getDateCreated());
        candidate.setTimeCreated(existing.getTimeCreated());
        candidate.setDataUpdatedDate(LocalDate.now());
        candidate.setDataUpdatedTime(LocalTime.now());

        boolean resumeReplaced = resumeBase64 != null && !resumeBase64.isBlank();
        UUID previousResumeDocumentId = existing.getResumeDocumentId();

        if (resumeReplaced) {
            byte[] decodedResume = decodeAndValidateResume(resumeBase64);
            /*
             * Upload the new document first. Only once it — and this update —
             * are successfully saved do we delete the old one below; the old
             * document is never removed before the new one is safely stored.
             */
            attachResume(candidate, decodedResume, authorization);
            /* A fresh upload always supersedes any legacy BYTEA. */
            candidate.setResume(null);
        }
        /*
         * candidate.resumeDocumentId / resumePresent / resume already carry
         * over the current DB values untouched when no new resume was
         * submitted — CandidateDtoMapper never mutates those fields, and this
         * object was fetched from the DB moments earlier by the controller.
         */

        Candidate updated;
        try {
            updated = candidateRepository.save(candidate);
            candidateRepository.flush();
        } catch (DataIntegrityViolationException ex) {
            throw new DuplicateCandidateException(normalizedEmail, ex);
        }

        if (resumeReplaced
                && previousResumeDocumentId != null
                && !previousResumeDocumentId.equals(updated.getResumeDocumentId())) {
            try {
                documentServiceClient.deleteDocument(previousResumeDocumentId, authorization);
            } catch (Exception ex) {
                log.warn(
                        "Failed to delete superseded resume document {} for candidate {} — the new resume is already saved; the old document is now orphaned in Document Service and may need manual cleanup.",
                        previousResumeDocumentId, updated.getId(), ex
                );
            }
        }

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new CandidateUpdatedEvent(
                    updated.getId(),
                    updated.getTenantId(),
                    updated.getEmail(),
                    updated.getName(),
                    updated.getRecruiter()
            ));
        }

        return updated;
    }

    @Override
    @Transactional
    public void delete(
            Integer candidateId,
            String tenantId,
            String actorUsername,
            String authorization
    ) {
        Candidate candidate = candidateRepository
                .findByIdAndTenantId(
                        candidateId,
                        tenantId
                )
                .orElseThrow(() ->
                        new CandidateNotFoundException(
                                "Candidate not found: " + candidateId
                        )
                );

        boolean archiveable =
                candidate.getName() != null
                        && candidate.getEmail() != null
                        && candidate.getClient() != null
                        && candidate.getProfile() != null;

        if (archiveable) {

            DeletedCandidate deletedCandidate =
                    new DeletedCandidate();

            deletedCandidate.setTenantId(
                    tenantId
            );

            deletedCandidate.setUsername(
                    actorUsername
            );

            deletedCandidate.setCandidateName(
                    candidate.getName()
            );

            deletedCandidate.setCandidateEmail(
                    candidate.getEmail()
            );

            deletedCandidate.setClient(
                    candidate.getClient()
            );

            deletedCandidate.setProfile(
                    candidate.getProfile()
            );

            deletedCandidate.setStatus(
                    "DELETED"
            );

            deletedCandidateRepository.save(
                    deletedCandidate
            );
        }

        UUID resumeDocumentId = candidate.getResumeDocumentId();

        candidateRepository.delete(candidate);

        if (resumeDocumentId != null) {
            /*
             * Best-effort — the candidate row is already gone; failing to
             * clean up its resume document in Document Service must not
             * block/undo the candidate deletion itself.
             */
            try {
                documentServiceClient.deleteDocument(resumeDocumentId, authorization);
            } catch (Exception ex) {
                log.warn(
                        "Failed to delete resume document {} for deleted candidate {} — it is now orphaned in Document Service and may need manual cleanup.",
                        resumeDocumentId, candidateId, ex
                );
            }
        }

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new CandidateDeletedEvent(
                    candidateId,
                    tenantId,
                    candidate.getEmail(),
                    actorUsername
            ));
        }
    }

    @Override
    @Transactional
    public int transferRecruiter(
            String tenantId,
            String fromRecruiter,
            String toRecruiter,
            Collection<Integer> candidateIds
    ) {
        if (candidateIds == null || candidateIds.isEmpty()) {
            return 0;
        }

        if (fromRecruiter == null || fromRecruiter.isBlank()) {
            throw new IllegalArgumentException(
                    "Source recruiter is required"
            );
        }

        if (toRecruiter == null || toRecruiter.isBlank()) {
            throw new IllegalArgumentException(
                    "Target recruiter is required"
            );
        }

        if (fromRecruiter.equals(toRecruiter)) {
            throw new InvalidRecruiterTransferException(
                    "Source and target recruiters must be different"
            );
        }

        int affected = candidateRepository.transferRecruiter(
                tenantId,
                fromRecruiter,
                toRecruiter,
                candidateIds
        );

        if (affected > 0 && eventPublisher != null) {
            eventPublisher.publishEvent(new CandidateTransferredEvent(
                    tenantId,
                    fromRecruiter,
                    toRecruiter,
                    candidateIds,
                    affected
            ));
        }

        return affected;
    }

    @Override
    public Page<Candidate> listAll(
            String tenantId,
            Pageable pageable
    ) {
        return candidateRepository.findAllByTenantIdOrderByIdAsc(
                tenantId,
                pageable
        );
    }

    @Override
    @Transactional
    public Map<String, Object> bulk(
            String tenantId,
            String action,
            Collection<Integer> ids,
            String value
    ) {
        if (ids == null || ids.isEmpty()) {
            throw new IllegalArgumentException("No candidates selected");
        }

        if (action == null || action.isBlank()) {
            throw new IllegalArgumentException("Action is required");
        }

        String normalizedAction = action.trim().toLowerCase();

        if (!Set.of("assign", "delete").contains(normalizedAction)) {
            throw new IllegalArgumentException(
                    "Unknown bulk action: " + action
            );
        }

        if (normalizedAction.equals("assign")
                && (value == null || value.isBlank())) {

            throw new IllegalArgumentException(
                    "Value is required for bulk action: " + normalizedAction
            );
        }

        List<Integer> candidateIds = new ArrayList<>(
                new LinkedHashSet<>(ids)
        );

        List<Candidate> candidates =
                candidateRepository.findAllByTenantIdAndIdIn(
                        tenantId,
                        candidateIds
                );

        Map<Integer, Candidate> candidatesById = new HashMap<>();

        for (Candidate candidate : candidates) {
            candidatesById.put(candidate.getId(), candidate);
        }

        int affected = 0;
        List<Map<String, Object>> skipped = new ArrayList<>();

        for (Integer id : candidateIds) {

            Candidate candidate = candidatesById.get(id);

            if (candidate == null) {
                skipped.add(Map.of(
                        "id", id,
                        "reason", "Candidate not found"
                ));
                continue;
            }

            try {
                switch (normalizedAction) {

                    case "assign" -> {
                        candidate.setRecruiter(
                                value.trim()
                        );
                        candidateRepository.save(candidate);
                        affected++;
                    }

                    case "delete" -> {
                        candidateRepository.delete(candidate);
                        affected++;
                    }

                    default -> throw new IllegalArgumentException(
                            "Unknown bulk action: " + action
                    );
                }

            } catch (IllegalArgumentException ex) {
                skipped.add(Map.of(
                        "id", id,
                        "reason",
                        ex.getMessage() == null
                                ? "Operation not allowed"
                                : ex.getMessage()
                ));
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("affected", affected);
        result.put("skipped", skipped);

        return result;
    }

    @Override
    public List<Candidate> listByRecruiter(
            String tenantId,
            String recruiter
    ) {
        return candidateRepository
                .findAllByTenantIdAndRecruiterOrderByIdDesc(
                        tenantId,
                        recruiter
                );
    }

    @Override
    @Transactional
    public Map<String, Object> transfer(
            String tenantId,
            String fromRecruiter,
            String toRecruiter,
            Collection<Integer> candidateIds
    ) {
        if (fromRecruiter == null || fromRecruiter.isBlank()) {
            throw new IllegalArgumentException(
                    "Source recruiter is required"
            );
        }

        if (toRecruiter == null || toRecruiter.isBlank()) {
            throw new IllegalArgumentException(
                    "Target recruiter is required"
            );
        }

        String source = fromRecruiter.trim();
        String target = toRecruiter.trim();

        if (source.equals(target)) {
            throw new InvalidRecruiterTransferException(
                    "Source and target recruiters must be different"
            );
        }

        long sourceCount =
                candidateRepository.countByTenantIdAndRecruiter(
                        tenantId,
                        source
                );

        if (sourceCount == 0) {
            throw new NoCandidatesToTransferException(
                    "No candidates found for recruiter: " + source
            );
        }

        int affected;

        if (candidateIds == null) {

            affected = candidateRepository.transferAllRecruiter(
                    tenantId,
                    source,
                    target
            );

        } else {

            if (candidateIds.isEmpty()) {
                // An explicit empty selection moves nothing (null means "all").
                affected = 0;
            } else {
                affected = candidateRepository.transferRecruiter(
                        tenantId,
                        source,
                        target,
                        candidateIds
                );
                // The update only touches the source recruiter's rows, so 0 means
                // none of the ids was theirs and nothing changed.
                if (affected == 0) {
                    throw new NoCandidatesToTransferException(
                            "None of the selected candidates belong to recruiter: " + source
                    );
                }
            }
        }

        if (affected > 0 && eventPublisher != null) {
            eventPublisher.publishEvent(new CandidateTransferredEvent(
                    tenantId,
                    source,
                    target,
                    candidateIds,
                    affected
            ));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("affected", affected);
        result.put("from", source);
        result.put("to", target);

        return result;
    }

    @Override
    @Transactional
    public Candidate transferSingle(
            Integer candidateId,
            String targetRecruiter,
            String tenantId
    ) {
        if (targetRecruiter == null || targetRecruiter.isBlank()) {
            throw new IllegalArgumentException("Target recruiter is required");
        }

        Candidate candidate = getById(candidateId, tenantId);

        String fromRecruiter = candidate.getRecruiter();
        String toRecruiter = targetRecruiter.trim();

        if (fromRecruiter != null && fromRecruiter.trim().equalsIgnoreCase(toRecruiter)) {
            throw new InvalidRecruiterTransferException("Source and target recruiters must be different");
        }

        candidate.setRecruiter(toRecruiter);
        Candidate saved = candidateRepository.save(candidate);

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new CandidateTransferredEvent(
                    tenantId,
                    fromRecruiter,
                    toRecruiter,
                    List.of(candidateId),
                    1
            ));
        }

        return saved;
    }

    @Override
    public ResumeDownloadData getResume(
            Integer candidateId,
            String tenantId,
            String authorization
    ) {
        Candidate candidate = candidateRepository
                .findByIdAndTenantId(candidateId, tenantId)
                .orElseThrow(() ->
                        new CandidateNotFoundException(
                                "Candidate not found: " + candidateId
                        )
                );

        if (candidate.getResumeDocumentId() != null) {
            DownloadedDocument document = documentServiceClient.downloadDocument(
                    candidate.getResumeDocumentId(), authorization
            );

            String[] nameAndExtension = splitFilename(
                    document.originalFilename(), document.contentType()
            );

            return new ResumeDownloadData(
                    document.data(),
                    nameAndExtension[0],
                    document.contentType() != null ? document.contentType() : "application/octet-stream",
                    nameAndExtension[1]
            );
        }

        /*
         * TEMPORARY fallback: candidates created before the Document Service
         * migration (see CandidateResumeMigrationService) may still only have
         * the legacy BYTEA column populated. Once every candidate has been
         * migrated, resumeDocumentId is never null when a resume exists and
         * this branch becomes unreachable — it is kept only so existing data
         * is not lost mid-migration, not as a permanent second storage path.
         */
        byte[] resume = candidate.getResume();

        if (resume == null || resume.length == 0) {
            throw new ResumeNotFoundException(
                    "Resume not found for candidate: " + candidateId
            );
        }

        ResumeTypeSniffer.ResumeType resumeType = ResumeTypeSniffer.sniff(resume);
        String safeName = ResumeTypeSniffer.buildSafeResumeName(candidate.getName());

        return new ResumeDownloadData(
                resume,
                safeName + "_resume",
                resumeType.mediaType(),
                resumeType.extension()
        );
    }

    /**
     * Decodes/validates the request's raw Base64 resume field. Shared by
     * {@link #create} and {@link #update} so both fail the same way on
     * malformed input, before any Document Service call is attempted.
     */
    private byte[] decodeAndValidateResume(String resumeBase64) {
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(resumeBase64);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "Resume must be valid Base64-encoded data", ex
            );
        }

        if (decoded.length == 0) {
            throw new IllegalArgumentException(
                    "Resume data is empty"
            );
        }

        if (decoded.length > 10 * 1024 * 1024) {
            throw new ResumeSizeLimitExceededException(
                    "Resume exceeds maximum allowed size of 10 MB"
            );
        }

        return decoded;
    }

    /**
     * Uploads {@code decodedResume} to Document Service under the candidate's
     * real, already-persisted ID and sets {@code resumeDocumentId}/
     * {@code resumePresent} on {@code candidate}. Never sets the legacy
     * {@code resume} BYTEA field — new uploads only ever go to Document
     * Service. Does not itself save {@code candidate}; callers persist it.
     */
    private void attachResume(
            Candidate candidate,
            byte[] decodedResume,
            String authorization
    ) {
        ResumeTypeSniffer.ResumeType resumeType = ResumeTypeSniffer.sniff(decodedResume);
        String filename = ResumeTypeSniffer.buildSafeResumeName(candidate.getName())
                + "_resume." + resumeType.extension();

        DocumentClientResponse response = documentServiceClient.uploadDocument(
                candidate.getId().toString(),
                filename,
                resumeType.mediaType(),
                decodedResume,
                authorization
        );

        candidate.setResumeDocumentId(response.documentId());
        candidate.setResumePresent(true);
    }

    private String[] splitFilename(String originalFilename, String contentType) {
        if (originalFilename != null && originalFilename.contains(".")) {
            int lastDot = originalFilename.lastIndexOf('.');
            return new String[]{
                    originalFilename.substring(0, lastDot),
                    originalFilename.substring(lastDot + 1)
            };
        }

        String extension = switch (contentType == null ? "" : contentType) {
            case "application/pdf" -> "pdf";
            case "application/msword" -> "doc";
            case "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx";
            case "text/plain" -> "txt";
            default -> "bin";
        };

        return new String[]{
                originalFilename != null ? originalFilename : "resume",
                extension
        };
    }

}