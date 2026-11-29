package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.offerservice.client.ApplicationSummary;
import com.handigital.talenthiring.offerservice.client.CandidateServiceClient;
import com.handigital.talenthiring.offerservice.client.CandidateSummary;
import com.handigital.talenthiring.offerservice.client.JobServiceClient;
import com.handigital.talenthiring.offerservice.client.JobSummary;
import com.handigital.talenthiring.offerservice.dto.CreateOfferRequest;
import com.handigital.talenthiring.offerservice.dto.OfferListResponse;
import com.handigital.talenthiring.offerservice.dto.OfferResponse;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.exception.ApplicationNotEligibleForOfferException;
import com.handigital.talenthiring.offerservice.exception.DuplicateOfferException;
import com.handigital.talenthiring.offerservice.exception.EmploymentTypeMismatchException;
import com.handigital.talenthiring.offerservice.exception.InvalidOfferRequestException;
import com.handigital.talenthiring.offerservice.exception.OfferNotFoundException;
import com.handigital.talenthiring.offerservice.exception.RateCardTrackRequiredException;
import com.handigital.talenthiring.offerservice.mapper.OfferMapper;
import com.handigital.talenthiring.offerservice.repository.OfferRepository;
import com.handigital.talenthiring.offerservice.security.AuthenticatedUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Offer workflows for the authenticated internal API.
 *
 * Offer Service owns offers only: application pipeline status stays with
 * application-service, candidate and job data with their services. Nothing
 * here writes to another service.
 */
@Service
public class OfferService {

    public static final ZoneId PROJECT_ZONE = ZoneId.of("Asia/Kolkata");

    /** Same tenant-wide visibility convention as interview-service. Everyone else sees only their own offers. */
    static final Set<String> TENANT_WIDE_USER_TYPES = Set.of("SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER");

    /**
     * Application statuses an offer may be raised from: the only states
     * application-service allows an offer outcome (OFFER_REJECTED /
     * OFFER_DECLINED) to follow, i.e. its "Offers Outstanding" stage.
     */
    static final Set<String> OFFER_ELIGIBLE_APPLICATION_STATUSES = Set.of("SELECTED", "NEGOTIATION");

    static final int MAX_PAGE_SIZE = 100;

    private static final String PENDING_PER_APPLICATION_INDEX = "uq_offers_tenant_application_pending";

    private final OfferRepository offerRepository;
    private final ApplicationServiceClient applicationServiceClient;
    private final CandidateServiceClient candidateServiceClient;
    private final JobServiceClient jobServiceClient;
    private final OfferMapper offerMapper;
    private final OfferCreationTransaction creationTransaction;
    private final com.handigital.talenthiring.offerservice.repository.OfferOutboxRepository outboxRepository;
    private final OfferOutcomeEvents outcomeEvents;

    /**
     * offer.offers.freelancer-requires-rate-card (P0, default false). When on,
     * a FREELANCER requisition takes no salaried offer and FREELANCER can no
     * longer be chosen on another job's offer. Off keeps the Batch 2 rules.
     * Not to be enabled before direct Rate Cards exist: RateCardService still
     * raises a card only under an ACCEPTED offer.
     */
    private final boolean freelancerRequiresRateCard;

    public OfferService(OfferRepository offerRepository,
                        ApplicationServiceClient applicationServiceClient,
                        CandidateServiceClient candidateServiceClient,
                        JobServiceClient jobServiceClient,
                        OfferMapper offerMapper,
                        OfferCreationTransaction creationTransaction) {
        this(offerRepository, applicationServiceClient, candidateServiceClient, jobServiceClient,
                offerMapper, creationTransaction, null, null);
    }

    public OfferService(OfferRepository offerRepository,
                        ApplicationServiceClient applicationServiceClient,
                        CandidateServiceClient candidateServiceClient,
                        JobServiceClient jobServiceClient,
                        OfferMapper offerMapper,
                        OfferCreationTransaction creationTransaction,
                        com.handigital.talenthiring.offerservice.repository.OfferOutboxRepository outboxRepository,
                        OfferOutcomeEvents outcomeEvents) {
        this(offerRepository, applicationServiceClient, candidateServiceClient, jobServiceClient,
                offerMapper, creationTransaction, outboxRepository, outcomeEvents, false);
    }

    @Autowired
    public OfferService(OfferRepository offerRepository,
                        ApplicationServiceClient applicationServiceClient,
                        CandidateServiceClient candidateServiceClient,
                        JobServiceClient jobServiceClient,
                        OfferMapper offerMapper,
                        OfferCreationTransaction creationTransaction,
                        com.handigital.talenthiring.offerservice.repository.OfferOutboxRepository outboxRepository,
                        OfferOutcomeEvents outcomeEvents,
                        @Value("${offer.offers.freelancer-requires-rate-card:false}") boolean freelancerRequiresRateCard) {
        this.offerRepository = offerRepository;
        this.applicationServiceClient = applicationServiceClient;
        this.candidateServiceClient = candidateServiceClient;
        this.jobServiceClient = jobServiceClient;
        this.offerMapper = offerMapper;
        this.creationTransaction = creationTransaction;
        this.outboxRepository = outboxRepository;
        this.outcomeEvents = outcomeEvents;
        this.freelancerRequiresRateCard = freelancerRequiresRateCard;
    }

    /** The P0 offer guard's setting, for reporting offer availability. */
    public boolean freelancerRequiresRateCard() {
        return freelancerRequiresRateCard;
    }

    /**
     * Deliberately not one transaction overall: the three downstream calls
     * happen before any database work, so no connection is held across HTTP.
     * The database work itself — the offer and its OFFER_REVIEW_LINK
     * notification outbox entry — is one transaction (OfferCreationTransaction).
     * The duplicate rule is still race-safe through the partial unique index.
     */
    public OfferResponse create(CreateOfferRequest request, AuthenticatedUser actor) {
        String tenantId = tenantOf(actor);

        // Cheap local checks first, before any downstream call.
        EmploymentType requestedType = parseEmploymentType(request.getEmploymentType());
        if (!request.getExpiresAt().isAfter(OffsetDateTime.now(PROJECT_ZONE))) {
            throw new InvalidOfferRequestException("expiresAt must be in the future");
        }

        // candidateId and jobId come from application-service, never from the request.
        ApplicationSummary application = applicationServiceClient.getApplication(request.getApplicationId(), tenantId);
        if (application.status() == null || !OFFER_ELIGIBLE_APPLICATION_STATUSES.contains(application.status())) {
            throw new ApplicationNotEligibleForOfferException(
                    "Application " + application.applicationId() + " is in status " + application.status()
                            + "; an offer can only be raised for an application in "
                            + String.join(" or ", OFFER_ELIGIBLE_APPLICATION_STATUSES.stream().sorted().toList())
                            + ".");
        }
        if (offerRepository.existsByTenantIdAndApplicationIdAndStatus(
                tenantId, application.applicationId(), OfferStatus.PENDING)) {
            throw duplicate(application.applicationId(), null);
        }

        CandidateSummary candidate = candidateServiceClient.getCandidate(application.candidateId(), tenantId);
        JobSummary job = jobServiceClient.getJob(application.jobId(), tenantId);

        EmploymentType employmentType = resolveEmploymentType(requestedType, job, freelancerRequiresRateCard);

        Offer offer = new Offer(
                tenantId,
                application.applicationId(),
                application.candidateId(),
                application.jobId(),
                actor.userId(),
                blankToNull(actor.username()),
                candidate.name().trim(),
                job.title().trim(),
                employmentType,
                request.getSalary(),
                request.getCurrency()
        );
        offer.setExpiresAt(request.getExpiresAt());

        try {
            // One transaction: the offer and its review-link notification (Step 10B) commit together.
            return offerMapper.toResponse(creationTransaction.persist(offer, candidate));
        } catch (DataIntegrityViolationException exception) {
            if (violates(exception, PENDING_PER_APPLICATION_INDEX)) {
                // Lost a race with a concurrent create for the same application.
                throw duplicate(application.applicationId(), exception);
            }
            throw exception;
        }
    }

    @Transactional(readOnly = true)
    public OfferResponse get(UUID offerId, AuthenticatedUser actor) {
        Offer offer = offerRepository.findByTenantIdAndId(tenantOf(actor), offerId)
                .filter(found -> canSee(found, actor))
                .orElseThrow(() -> notFound(offerId));
        return offerMapper.toResponse(offer);
    }

    @Transactional(readOnly = true)
    public OfferListResponse list(AuthenticatedUser actor, UUID applicationId, Integer candidateId, UUID jobId,
                                  String status, Integer creatorUserId, int page, int size) {
        if (page < 1) {
            throw new InvalidOfferRequestException("page must be greater than or equal to 1");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidOfferRequestException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        OfferStatus statusFilter = parseStatus(status);

        Integer creatorFilter = creatorUserId;
        if (!isTenantWide(actor)) {
            if (creatorUserId != null && !creatorUserId.equals(actor.userId())) {
                // Asking for someone else's offers without tenant-wide visibility: nothing to show.
                return new OfferListResponse(List.of(), 0, page, size, 0);
            }
            creatorFilter = actor.userId();
        }

        // Newest first; id breaks ties so paging is stable.
        PageRequest pageable = PageRequest.of(page - 1, size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id")));

        Page<Offer> result = offerRepository.search(
                tenantOf(actor), applicationId, candidateId, jobId, statusFilter, creatorFilter, pageable);

        List<OfferResponse> items = result.getContent().stream().map(offerMapper::toResponse).toList();
        long total = result.getTotalElements();
        int pages = total == 0 ? 0 : result.getTotalPages();
        return new OfferListResponse(items, total, page, size, pages);
    }

    /**
     * Soft transition PENDING -> WITHDRAWN; the row is kept. The row lock
     * makes concurrent withdrawals queue: the first wins, the rest see
     * WITHDRAWN and get 409. Application status is not touched.
     */
    @Transactional
    public OfferResponse withdraw(UUID offerId, AuthenticatedUser actor) {
        Offer offer = offerRepository.findByTenantIdAndIdForUpdate(tenantOf(actor), offerId)
                .filter(found -> canSee(found, actor))
                .orElseThrow(() -> notFound(offerId));

        OfferStatusTransitions.require(offer.getStatus(), OfferStatus.WITHDRAWN);

        offer.setStatus(OfferStatus.WITHDRAWN);
        offer.setWithdrawnAt(OffsetDateTime.now(PROJECT_ZONE));
        return offerMapper.toResponse(offerRepository.saveAndFlush(offer));
    }

    /**
     * Resolves the latest offer for an application viewed in the Candidate Portal.
     * Enforces bound candidate ownership and tenant isolation.
     * Another candidate's offer or a missing offer returns 404.
     */
    public OfferResponse getMyOfferForApplication(UUID applicationId, AuthenticatedUser actor) {
        Integer candidateId = requireBoundCandidateId(actor);
        String tenantId = tenantOf(actor);
        Offer offer = offerRepository.findFirstByTenantIdAndApplicationIdOrderByCreatedAtDesc(tenantId, applicationId)
                .filter(found -> candidateId.equals(found.getCandidateId()))
                .orElseThrow(() -> notFound(applicationId));
        return offerMapper.toResponse(offer);
    }

    /**
     * Resolves all offers for an application viewed in the Candidate Portal,
     * ordered by createdAt DESC (latest at top, oldest at bottom).
     */
    public List<OfferResponse> getMyOffersForApplication(UUID applicationId, AuthenticatedUser actor) {
        Integer candidateId = requireBoundCandidateId(actor);
        String tenantId = tenantOf(actor);
        List<Offer> offers = offerRepository.findAllByTenantIdAndApplicationIdOrderByCreatedAtDesc(tenantId, applicationId)
                .stream()
                .filter(found -> candidateId.equals(found.getCandidateId()))
                .toList();
        if (offers.isEmpty()) {
            throw notFound(applicationId);
        }
        return offers.stream().map(offerMapper::toResponse).toList();
    }

    /**
     * Candidate Portal: candidate answers an offer (ACCEPT or DECLINE).
     * Enforces bound candidate ownership and tenant isolation.
     * Another candidate's offer returns 404.
     */
    @Transactional
    public OfferResponse respondToMyOffer(UUID applicationId, com.handigital.talenthiring.offerservice.dto.CandidateOfferRespondRequest request, AuthenticatedUser actor) {
        Integer candidateId = requireBoundCandidateId(actor);
        String tenantId = tenantOf(actor);
        OfferStatus target = parseDecision(request.decision());

        Offer offer = offerRepository.findFirstByTenantIdAndApplicationIdAndStatusForUpdate(
                tenantId, applicationId, OfferStatus.PENDING)
                .filter(found -> candidateId.equals(found.getCandidateId()))
                .orElseThrow(() -> notFound(applicationId));

        if (offer.getExpiresAt() != null && offer.getExpiresAt().isBefore(OffsetDateTime.now(PROJECT_ZONE))) {
            throw new com.handigital.talenthiring.offerservice.exception.OfferExpiredException("This offer has expired and can no longer be accepted or declined.");
        }

        OfferStatusTransitions.require(offer.getStatus(), target);
        OffsetDateTime now = OffsetDateTime.now(PROJECT_ZONE).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        offer.setStatus(target);
        if (target == OfferStatus.ACCEPTED) {
            offer.setAcceptedAt(now);
        } else {
            offer.setDeclinedAt(now);
            offer.setDeclineReason(blankToNull(request.reason()));
        }
        Offer saved = offerRepository.saveAndFlush(offer);
        if (outboxRepository != null && outcomeEvents != null) {
            outboxRepository.saveAndFlush(outcomeEvents.outcomeOf(saved, now));
        }
        return offerMapper.toResponse(saved);
    }

    private Integer requireBoundCandidateId(AuthenticatedUser actor) {
        if (actor == null || !actor.isBoundCandidate()) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "The candidate portal requires a candidate account linked to a candidate profile."
            );
        }
        return actor.candidateId();
    }

    private static OfferStatus parseDecision(String decision) {
        if (decision != null) {
            switch (decision.trim().toUpperCase()) {
                case "ACCEPT" -> {
                    return OfferStatus.ACCEPTED;
                }
                case "DECLINE" -> {
                    return OfferStatus.DECLINED;
                }
                default -> {
                }
            }
        }
        throw new com.handigital.talenthiring.offerservice.exception.InvalidOfferDecisionException("decision must be ACCEPT or DECLINE.");
    }

    /**
     * Non-FREELANCER types belong to the job, so they must match job-service.
     *
     * <p>Guard off (default, Batch 2 rules): FREELANCER is the one type the
     * offer itself may select, whatever the job — legacy freelance requisitions
     * were stored as TEMPORARY, so this is how their hires reach the Freelancer
     * Portal. Guard on: a FREELANCER requisition is engaged through a Rate Card
     * (409), and FREELANCER must match the job like every other type.
     */
    static EmploymentType resolveEmploymentType(EmploymentType requested, JobSummary job,
                                                boolean freelancerRequiresRateCard) {
        if (freelancerRequiresRateCard) {
            if (EmploymentType.FREELANCER.name().equals(job.employmentType())) {
                throw new RateCardTrackRequiredException(
                        "Freelancer requisitions use a Rate Card instead of an Offer. "
                                + "Raise a Rate Card for this application.");
            }
            if (requested == EmploymentType.FREELANCER) {
                throw new EmploymentTypeMismatchException(
                        "employmentType FREELANCER does not match the job's employment type "
                                + job.employmentType() + ". Use the job's type.");
            }
        } else if (requested == EmploymentType.FREELANCER) {
            return requested;
        }
        if (!requested.name().equals(job.employmentType())) {
            throw new EmploymentTypeMismatchException(
                    "employmentType " + requested + " does not match the job's employment type "
                            + job.employmentType() + (freelancerRequiresRateCard
                            ? ". Use the job's type."
                            : ". Use the job's type, or FREELANCER."));
        }
        return requested;
    }

    private static EmploymentType parseEmploymentType(String value) {
        try {
            return EmploymentType.valueOf(value.trim());
        } catch (IllegalArgumentException exception) {
            throw new InvalidOfferRequestException("employmentType must be one of " + allowedValues(EmploymentType.values()));
        }
    }

    private static OfferStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return OfferStatus.valueOf(status.trim());
        } catch (IllegalArgumentException exception) {
            throw new InvalidOfferRequestException("status must be one of " + allowedValues(OfferStatus.values()));
        }
    }

    private static String allowedValues(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).collect(Collectors.joining(", "));
    }

    static boolean canSee(Offer offer, AuthenticatedUser actor) {
        return isTenantWide(actor) || actor.userId().equals(offer.getCreatorUserId());
    }

    private static boolean isTenantWide(AuthenticatedUser actor) {
        return actor.userType() != null && TENANT_WIDE_USER_TYPES.contains(actor.userType());
    }

    static String tenantOf(AuthenticatedUser actor) {
        if (actor == null || actor.tenantId() == null || actor.tenantId().isBlank()) {
            throw new InsufficientAuthenticationException("Authenticated tenant is missing");
        }
        return actor.tenantId();
    }

    private static boolean violates(DataIntegrityViolationException exception, String constraintName) {
        String detail = NestedExceptionUtils.getMostSpecificCause(exception).getMessage();
        return detail != null && detail.contains(constraintName);
    }

    private static DuplicateOfferException duplicate(UUID applicationId, Throwable cause) {
        return new DuplicateOfferException(
                "Application " + applicationId + " already has a pending offer. Withdraw it before raising another.",
                cause);
    }

    static OfferNotFoundException notFound(UUID offerId) {
        return new OfferNotFoundException("Offer " + offerId + " was not found.");
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
