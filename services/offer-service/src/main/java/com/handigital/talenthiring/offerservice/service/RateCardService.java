package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.offerservice.client.ApplicationSummary;
import com.handigital.talenthiring.offerservice.client.JobServiceClient;
import com.handigital.talenthiring.offerservice.client.JobSummary;
import com.handigital.talenthiring.offerservice.dto.CreateRateCardRequest;
import com.handigital.talenthiring.offerservice.exception.RateCardApplicationNotEligibleException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Optional;
import com.handigital.talenthiring.offerservice.dto.EmploymentTypeOption;
import com.handigital.talenthiring.offerservice.dto.RateCardListResponse;
import com.handigital.talenthiring.offerservice.dto.RateCardResponse;
import com.handigital.talenthiring.offerservice.dto.RateCardRulesResponse;
import com.handigital.talenthiring.offerservice.dto.UpdateRateCardRequest;
import com.handigital.talenthiring.offerservice.entity.BillingType;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.entity.RateCard;
import com.handigital.talenthiring.offerservice.entity.RateCardEvent;
import com.handigital.talenthiring.offerservice.entity.RateCardEventAction;
import com.handigital.talenthiring.offerservice.entity.RateCardStatus;
import com.handigital.talenthiring.offerservice.exception.DuplicateRateCardException;
import com.handigital.talenthiring.offerservice.exception.EmploymentTypeMismatchException;
import com.handigital.talenthiring.offerservice.exception.InvalidRateCardRequestException;
import com.handigital.talenthiring.offerservice.exception.RateCardNotEditableException;
import com.handigital.talenthiring.offerservice.exception.RateCardNotFoundException;
import com.handigital.talenthiring.offerservice.exception.RateCardOfferNotEligibleException;
import com.handigital.talenthiring.offerservice.mapper.RateCardMapper;
import com.handigital.talenthiring.offerservice.repository.OfferOutboxRepository;
import com.handigital.talenthiring.offerservice.repository.OfferRepository;
import com.handigital.talenthiring.offerservice.repository.RateCardEventRepository;
import com.handigital.talenthiring.offerservice.repository.RateCardRepository;
import com.handigital.talenthiring.offerservice.repository.RateCardVersionStore;
import com.handigital.talenthiring.offerservice.security.AuthenticatedUser;
import com.handigital.talenthiring.offerservice.security.PublicRateCardTokenService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Staff side of rate cards (migration plan Batch 2), ported from legacy
 * {@code services/rate_card_service.py}.
 *
 * <ul>
 *   <li>A card is raised only under an offer in the caller's tenant that the
 *       caller may see, and that is ACCEPTED. candidateId, applicationId and
 *       jobId come from that offer.</li>
 *   <li>One live card per offer (DRAFT, SENT, REVISION_REQUESTED or ACCEPTED),
 *       and one card under negotiation per candidate (DRAFT, SENT or
 *       REVISION_REQUESTED) across offers: a second gets 409. An ACCEPTED card
 *       does not stop a re-hired candidate getting a card under the new offer.</li>
 *   <li>Terms change only in DRAFT or REVISION_REQUESTED; a reissue after a
 *       revision request bumps the version.</li>
 *   <li>Accepting re-checks the offer.</li>
 *   <li>Every action appends a rate_card_events row in the same transaction.</li>
 * </ul>
 *
 * <p>Visibility follows offers: SYSTEM_ADMIN, MANAGEMENT and HR_MANAGER see the
 * whole tenant; anyone else sees the cards they raised and the cards under
 * offers they raised. Anything else answers 404, never 403.
 *
 * <p>{@code send} sends no candidate email yet (Batch 4); staff record the
 * candidate's answer with accept-on-behalf or request-revision-on-behalf.
 *
 * <p>Pipeline milestones (Batch 3): send and accept-on-behalf write
 * RateCardSent / RateCardAccepted to offer_outbox in the same transaction, so
 * the card change and its event commit or roll back together. RateCardSent is
 * written only for the first send under an offer — a reissue, or a new card
 * after a withdrawal, leaves the application at RATE_CARD_SENT, so there is
 * nothing more to tell. Revision requests and withdrawals write no event.
 *
 * <p>History (V12): every change is mirrored into rate_card_versions in the same
 * transaction through {@link RateCardVersionStore}. The DRAFT version is edited
 * in place; send dispatches it (the database stamps sent_at and the terms
 * digest); a reissue inserts version n+1 as SENT and supersedes version n.
 * Terms edited while REVISION_REQUESTED stay on the head until that reissue,
 * because a version the candidate has seen is never changed.
 */
@Service
public class RateCardService {

    static final int MAX_PAGE_SIZE = 100;

    private static final String LIVE_PER_OFFER_INDEX = "uq_rate_cards_tenant_offer_live";
    private static final String NEGOTIATING_PER_CANDIDATE_INDEX = "uq_rate_cards_tenant_candidate_negotiating";
    private static final String LIVE_PER_APPLICATION_INDEX = "uq_rate_cards_tenant_application_live";

    private final RateCardRepository rateCardRepository;
    private final RateCardEventRepository eventRepository;
    private final OfferRepository offerRepository;
    private final OfferOutboxRepository outboxRepository;
    private final RateCardOutcomeEvents outcomeEvents;
    private final RateCardMapper mapper;
    private final RateCardVersionStore versionStore;
    private final ApplicationServiceClient applicationServiceClient;
    private final JobServiceClient jobServiceClient;
    private final TransactionTemplate transactionTemplate;
    private final PublicRateCardTokenService publicRateCardTokenService;
    private final String frontendBaseUrl;

    /** How long a sent version stays open for the candidate's answer (public_token_expires_at). */
    private final int responseWindowDays;

    /** Marks acceptance evidence recorded by staff rather than signed by the candidate. */
    static final String ON_BEHALF_CONSENT_VERSION = "STAFF_ON_BEHALF_V1";

    public RateCardService(RateCardRepository rateCardRepository, RateCardEventRepository eventRepository,
                           OfferRepository offerRepository, OfferOutboxRepository outboxRepository,
                           RateCardOutcomeEvents outcomeEvents, RateCardMapper mapper,
                           RateCardVersionStore versionStore,
                           ApplicationServiceClient applicationServiceClient,
                           JobServiceClient jobServiceClient,
                           PlatformTransactionManager transactionManager,
                           PublicRateCardTokenService publicRateCardTokenService,
                           @Value("${frontend.base-url:http://localhost:5173}") String frontendBaseUrl,
                           @Value("${offer.rate-cards.response-window-days:14}") int responseWindowDays) {
        if (responseWindowDays < 1) {
            throw new IllegalArgumentException("offer.rate-cards.response-window-days must be 1 or more");
        }
        this.rateCardRepository = rateCardRepository;
        this.eventRepository = eventRepository;
        this.offerRepository = offerRepository;
        this.outboxRepository = outboxRepository;
        this.outcomeEvents = outcomeEvents;
        this.mapper = mapper;
        this.versionStore = versionStore;
        this.applicationServiceClient = applicationServiceClient;
        this.jobServiceClient = jobServiceClient;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.publicRateCardTokenService = publicRateCardTokenService;
        this.frontendBaseUrl = frontendBaseUrl.endsWith("/")
                ? frontendBaseUrl.substring(0, frontendBaseUrl.length() - 1)
                : frontendBaseUrl;
        this.responseWindowDays = responseWindowDays;
    }

    // --------------------------------------------------------------- rules

    public RateCardRulesResponse rules() {
        Map<String, RateCardRulesResponse.EmploymentTypeRule> byType = new LinkedHashMap<>();
        for (EmploymentType type : EmploymentType.values()) {
            byType.put(type.name(), new RateCardRulesResponse.EmploymentTypeRule(
                    RateCardRules.category(type), names(RateCardRules.billingTypesFor(type))));
        }
        return new RateCardRulesResponse(
                Arrays.stream(EmploymentType.values()).map(Enum::name).toList(),
                RateCardRules.AUTO_INVOICEABLE.stream().map(Enum::name).sorted().toList(),
                names(RateCardRules.capRequiredFor()),
                byType);
    }

    /** All bases, or those legal for one employment type. */
    public List<String> billingTypes(String employmentType) {
        if (employmentType == null || employmentType.isBlank()) {
            return Arrays.stream(BillingType.values()).map(Enum::name).toList();
        }
        return names(RateCardRules.billingTypesFor(RateCardRules.parseEmploymentType(employmentType)));
    }

    /** @param freelancerRequiresRateCard the offer guard's current setting, owned by OfferService */
    public List<EmploymentTypeOption> employmentTypes(boolean freelancerRequiresRateCard) {
        return Arrays.stream(EmploymentType.values())
                .map(type -> new EmploymentTypeOption(type.name(), EmploymentTypes.toHrms(type).orElse(null),
                        RateCardRules.category(type), RateCardRules.commercialTrack(type),
                        RateCardRules.offerAvailable(type, freelancerRequiresRateCard)))
                .toList();
    }

    // --------------------------------------------------------------- reads

    @Transactional(readOnly = true)
    public RateCardListResponse list(AuthenticatedUser actor, Integer candidateId, UUID offerId, String status,
                                     int page, int size) {
        if (page < 1) {
            throw new InvalidRateCardRequestException("page must be greater than or equal to 1");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidRateCardRequestException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        RateCardStatus statusFilter = RateCardRules.parseStatus(status);
        Integer visibleTo = isTenantWide(actor) ? null : actor.userId();

        PageRequest pageable = PageRequest.of(page - 1, size,
                Sort.by(Sort.Order.desc("updatedAt"), Sort.Order.desc("createdAt"), Sort.Order.asc("id")));
        Page<RateCard> result = rateCardRepository.search(
                OfferService.tenantOf(actor), candidateId, offerId, statusFilter, visibleTo, pageable);

        List<RateCardResponse> items = result.getContent().stream().map(mapper::toResponse).toList();
        long total = result.getTotalElements();
        int pages = total == 0 ? 0 : result.getTotalPages();
        return new RateCardListResponse(items, total, page, size, pages);
    }

    @Transactional(readOnly = true)
    public RateCardResponse get(UUID rateCardId, AuthenticatedUser actor) {
        String tenantId = OfferService.tenantOf(actor);
        RateCard card = rateCardRepository.findByTenantIdAndId(tenantId, rateCardId)
                .orElseThrow(() -> notFound(rateCardId));
        requireVisible(card, offerOf(card), actor);
        return mapper.toResponse(card);
    }

    
    @Transactional(readOnly = true)
    public java.util.List<RateCardResponse> getMyRateCardsForApplication(UUID applicationId, AuthenticatedUser actor) {
        Integer candidateId = requireBoundCandidateId(actor);
        String tenantId = OfferService.tenantOf(actor);
        java.util.List<RateCard> cards = rateCardRepository.findAllByTenantIdAndApplicationIdOrderByUpdatedAtDescCreatedAtDesc(tenantId, applicationId)
                .stream()
                .filter(found -> candidateId.equals(found.getCandidateId()))
                .toList();
        return cards.stream().map(mapper::toResponse).toList();
    }

    @Transactional
    public RateCardResponse respondToMyRateCard(UUID applicationId,
                                                com.handigital.talenthiring.offerservice.dto.CandidateOfferRespondRequest request,
                                                AuthenticatedUser actor) {
        if (request == null || request.decision() == null || request.decision().isBlank()) {
            throw new InvalidRateCardRequestException("decision is required (ACCEPT or REQUEST_REVISION)");
        }
        Integer candidateId = requireBoundCandidateId(actor);
        String tenantId = OfferService.tenantOf(actor);
        RateCard card = rateCardRepository.findAllByTenantIdAndApplicationIdOrderByUpdatedAtDescCreatedAtDesc(tenantId, applicationId)
                .stream()
                .filter(found -> candidateId.equals(found.getCandidateId()))
                .findFirst()
                .orElseThrow(() -> notFound(applicationId));

        String decision = request.decision().trim().toUpperCase();
        if ("ACCEPT".equals(decision)) {
            RateCardRules.requireTransition(card.getStatus(), RateCardStatus.ACCEPTED);
            card.setStatus(RateCardStatus.ACCEPTED);
            card.setAcceptedAt(now());
            RateCard saved = rateCardRepository.saveAndFlush(card);
            int cardVersion = versionStore.currentVersionNumber(saved.getId());
            versionStore.accept(saved.getId(), onBehalfEvidence(saved, cardVersion, actor));
            outboxRepository.saveAndFlush(outcomeEvents.accepted(saved, cardVersion, saved.getAcceptedAt()));
            record(saved, RateCardEventAction.ACCEPTED_ON_BEHALF, actor,
                    "v" + saved.getVersion() + " accepted by candidate via portal");
            return mapper.toResponse(saved);
        } else if ("REQUEST_REVISION".equals(decision) || "REVISION_REQUESTED".equals(decision) || "DECLINE".equals(decision)) {
            RateCardRules.requireTransition(card.getStatus(), RateCardStatus.REVISION_REQUESTED);
            String notes = request.reason() != null && !request.reason().isBlank()
                    ? request.reason().trim()
                    : "Revision requested by candidate";
            card.setStatus(RateCardStatus.REVISION_REQUESTED);
            card.setRevisionNotes(notes);
            RateCard saved = rateCardRepository.saveAndFlush(card);
            versionStore.requestRevision(saved.getId(), notes, actor.userId(), blankToNull(actor.username()));
            record(saved, RateCardEventAction.REVISION_REQUESTED_ON_BEHALF, actor, notes);
            return mapper.toResponse(saved);
        } else {
            throw new InvalidRateCardRequestException("decision must be ACCEPT or REQUEST_REVISION");
        }
    }

    private static Integer requireBoundCandidateId(AuthenticatedUser actor) {
        if (actor == null || !actor.isBoundCandidate()) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "The candidate portal requires a candidate account linked to a candidate profile."
            );
        }
        return actor.candidateId();
    }

// -------------------------------------------------------------- create

    /**
     * Two hiring flows (Spec v1.0): a FREELANCER job's hire is engaged through a
     * rate card raised on the application, with no offer; the legacy flow raises
     * a card under an ACCEPTED offer. Not one transaction overall: for the
     * freelancer flow the application-service and job-service calls happen
     * before any database work, so no connection is held across HTTP.
     */
    public RateCardResponse create(CreateRateCardRequest request, AuthenticatedUser actor) {
        boolean underOffer = request.offerId() != null;
        if (underOffer == (request.applicationId() != null)) {
            throw new InvalidRateCardRequestException("Send exactly one of applicationId (freelancer hiring)"
                    + " or offerId (a card under an accepted offer).");
        }
        if (underOffer) {
            return transactionTemplate.execute(status -> createUnderOffer(request, actor));
        }
        String tenantId = OfferService.tenantOf(actor);
        ApplicationSummary application = applicationServiceClient.getApplication(request.applicationId(), tenantId);
        if (request.candidateId() != null && !request.candidateId().equals(application.candidateId())) {
            throw new RateCardApplicationNotEligibleException(
                    "Application " + application.applicationId() + " belongs to a different candidate.");
        }
        if (application.status() == null
                || !OfferService.OFFER_ELIGIBLE_APPLICATION_STATUSES.contains(application.status())) {
            throw new RateCardApplicationNotEligibleException("Application " + application.applicationId()
                    + " is in status " + application.status() + "; a rate card can only be raised for an application in "
                    + String.join(" or ", OfferService.OFFER_ELIGIBLE_APPLICATION_STATUSES.stream().sorted().toList())
                    + ".");
        }
        JobSummary job = jobServiceClient.getJob(application.jobId(), tenantId);
        if (!EmploymentType.FREELANCER.name().equals(job.employmentType())) {
            throw new RateCardApplicationNotEligibleException("The job for application "
                    + application.applicationId() + " is " + job.employmentType()
                    + ". Rate cards are raised directly only for FREELANCER jobs; other jobs take an offer.");
        }
        return transactionTemplate.execute(status -> createForApplication(tenantId, application, request, actor));
    }

    private RateCardResponse createForApplication(String tenantId, ApplicationSummary application,
                                                  CreateRateCardRequest request, AuthenticatedUser actor) {
        Terms terms = resolveTerms(EmploymentType.FREELANCER, null, "a freelancer card's",
                request.employmentType(), request.billingType(), request.currency(), request.rate(),
                request.maxHours(), request.role(), request.project(), request.startDate(), request.endDate(),
                request.notes());

        if (rateCardRepository.existsByTenantIdAndApplicationIdAndOfferIdIsNullAndStatusIn(
                tenantId, application.applicationId(), RateCardRules.LIVE)) {
            throw duplicateForApplication(application.applicationId(), null);
        }
        if (rateCardRepository.existsByTenantIdAndCandidateIdAndStatusIn(
                tenantId, application.candidateId(), RateCardRules.NEGOTIATING)) {
            throw duplicateForCandidate(application.candidateId(), null);
        }

        RateCard card = RateCard.forApplication(tenantId, application.applicationId(), application.candidateId(),
                application.jobId(), actor.userId(), blankToNull(actor.username()));
        terms.applyTo(card);
        RateCard saved;
        try {
            saved = rateCardRepository.saveAndFlush(card);
        } catch (DataIntegrityViolationException exception) {
            if (violates(exception, LIVE_PER_APPLICATION_INDEX)) {
                throw duplicateForApplication(application.applicationId(), exception);
            }
            if (violates(exception, NEGOTIATING_PER_CANDIDATE_INDEX)) {
                throw duplicateForCandidate(application.candidateId(), exception);
            }
            throw exception;
        }
        versionStore.insertDraft(saved.getId(), actor.userId(), blankToNull(actor.username()));
        record(saved, RateCardEventAction.CREATED, actor, describe(saved));
        return mapper.toResponse(saved);
    }

    private RateCardResponse createUnderOffer(CreateRateCardRequest request, AuthenticatedUser actor) {
        String tenantId = OfferService.tenantOf(actor);
        // Locked so two creates under one offer queue; the partial unique indexes
        // still decide races between different offers of the same candidate.
        Offer offer = offerRepository.findByTenantIdAndIdForUpdate(tenantId, request.offerId())
                .filter(found -> OfferService.canSee(found, actor))
                .orElseThrow(() -> new RateCardOfferNotEligibleException(
                        "Offer " + request.offerId() + " was not found."));
        if (request.candidateId() != null && !request.candidateId().equals(offer.getCandidateId())) {
            throw new RateCardOfferNotEligibleException(
                    "Offer " + offer.getId() + " belongs to a different candidate.");
        }
        requireAccepted(offer, "raised against");

        Terms terms = resolveTerms(offer.getEmploymentType(), offer.getCurrency(), "the offer's",
                request.employmentType(), request.billingType(), request.currency(),
                request.rate(), request.maxHours(), request.role(), request.project(), request.startDate(),
                request.endDate(), request.notes());

        if (rateCardRepository.existsByTenantIdAndOfferIdAndStatusIn(tenantId, offer.getId(), RateCardRules.LIVE)) {
            throw duplicateForOffer(offer.getId(), null);
        }
        if (rateCardRepository.existsByTenantIdAndCandidateIdAndStatusIn(
                tenantId, offer.getCandidateId(), RateCardRules.NEGOTIATING)) {
            throw duplicateForCandidate(offer.getCandidateId(), null);
        }

        RateCard card = new RateCard(tenantId, offer, actor.userId(), blankToNull(actor.username()));
        terms.applyTo(card);
        RateCard saved;
        try {
            saved = rateCardRepository.saveAndFlush(card);
        } catch (DataIntegrityViolationException exception) {
            if (violates(exception, LIVE_PER_OFFER_INDEX)) {
                throw duplicateForOffer(offer.getId(), exception);
            }
            if (violates(exception, NEGOTIATING_PER_CANDIDATE_INDEX)) {
                throw duplicateForCandidate(offer.getCandidateId(), exception);
            }
            throw exception;
        }
        versionStore.insertDraft(saved.getId(), actor.userId(), blankToNull(actor.username()));
        record(saved, RateCardEventAction.CREATED, actor, describe(saved));
        return mapper.toResponse(saved);
    }

    // -------------------------------------------------------------- update

    @Transactional
    public RateCardResponse update(UUID rateCardId, UpdateRateCardRequest request, AuthenticatedUser actor) {
        RateCard card = lockVisible(rateCardId, actor);
        if (!RateCardRules.isEditable(card.getStatus())) {
            throw new RateCardNotEditableException("A rate card in status " + card.getStatus()
                    + " cannot be edited. Editable states: DRAFT, REVISION_REQUESTED.");
        }
        Optional<Offer> offer = offerOf(card);
        String before = describe(card);
        resolveTerms(card.getEmploymentType(), offer.map(Offer::getCurrency).orElse(card.getCurrency()),
                offer.isPresent() ? "the offer's" : "a freelancer card's",
                request.employmentType(), request.billingType(), request.currency(), request.rate(),
                request.maxHours(), request.role(), request.project(), request.startDate(), request.endDate(),
                request.notes()).applyTo(card);
        RateCard saved = rateCardRepository.saveAndFlush(card);
        if (saved.getStatus() == RateCardStatus.DRAFT) {
            versionStore.syncDraftTerms(saved.getId());
        }
        record(saved, RateCardEventAction.UPDATED, actor, before + " -> " + describe(saved));
        return mapper.toResponse(saved);
    }

    // ---------------------------------------------------------- transitions

    /** Issues the card to the candidate; a card returned for revision is reissued as version n+1. */
    @Transactional
    public RateCardResponse send(UUID rateCardId, AuthenticatedUser actor) {
        RateCard card = lockVisible(rateCardId, actor);
        RateCardRules.requireTransition(card.getStatus(), RateCardStatus.SENT);
        requireSendable(card);
        boolean reissued = card.getStatus() == RateCardStatus.REVISION_REQUESTED;
        UUID previousVersionId = card.getCurrentVersionId();
        if (reissued) {
            card.setVersion(card.getVersion() + 1);
            card.setRevisionNotes(null);
            card.setCurrentVersionId(UUID.randomUUID());
        }
        card.setStatus(RateCardStatus.SENT);
        OffsetDateTime sentAt = now();
        card.setSentAt(sentAt);
        RateCard saved = rateCardRepository.saveAndFlush(card);
        // No candidate link is issued yet (Batch 4); the token id and expiry are
        // the dispatch evidence V12 requires and the window the answer is due in.
        PublicRateCardTokenService.IssuedToken issuedToken = publicRateCardTokenService.issue(
                saved.getId(), saved.getTenantId(), saved.getVersion());
        String tokenJti = issuedToken.jti();
        OffsetDateTime tokenExpiresAt = issuedToken.expiresAt().atZone(OfferService.PROJECT_ZONE).toOffsetDateTime();
        if (reissued) {
            versionStore.reissue(saved.getId(), previousVersionId, actor.userId(), blankToNull(actor.username()),
                    tokenJti, tokenExpiresAt);
        } else {
            versionStore.dispatch(saved.getId(), tokenJti, tokenExpiresAt);
        }
        record(saved, reissued ? RateCardEventAction.REISSUED : RateCardEventAction.SENT, actor,
                "v" + saved.getVersion() + " sent to candidate");
        outboxRepository.insertIfAbsent(outcomeEvents.sent(saved, versionStore.currentVersionNumber(saved.getId()),
                saved.getSentAt()));
        String reviewUrl = frontendBaseUrl + "/rate-card/" + issuedToken.token();
        return mapper.toResponse(saved).withPublicLink(reviewUrl, tokenExpiresAt);
    }

    @Transactional
    public RateCardResponse withdraw(UUID rateCardId, String reason, AuthenticatedUser actor) {
        RateCard card = lockVisible(rateCardId, actor);
        RateCardRules.requireTransition(card.getStatus(), RateCardStatus.WITHDRAWN);
        String trimmed = reason.trim();
        OffsetDateTime now = now();
        card.setStatus(RateCardStatus.WITHDRAWN);
        card.setWithdrawnReason(trimmed);
        card.setSupersededAt(now);
        RateCard saved = rateCardRepository.saveAndFlush(card);
        versionStore.withdraw(saved.getId(), trimmed, actor.userId(), blankToNull(actor.username()));
        record(saved, RateCardEventAction.WITHDRAWN, actor, trimmed);
        return mapper.toResponse(saved);
    }

    /** Staff record that the candidate accepted these terms. A card under an offer re-checks the offer first. */
    @Transactional
    public RateCardResponse acceptOnBehalf(UUID rateCardId, AuthenticatedUser actor) {
        RateCard card = lockVisible(rateCardId, actor);
        RateCardRules.requireTransition(card.getStatus(), RateCardStatus.ACCEPTED);
        Optional<Offer> underOffer = offerOf(card);
        if (underOffer.isPresent()) {
            Offer offer = underOffer.get();
            if (!offer.getCandidateId().equals(card.getCandidateId())) {
                throw new RateCardOfferNotEligibleException(
                        "Offer " + offer.getId() + " belongs to a different candidate.");
            }
            requireAccepted(offer, "accepted for");
        }
        card.setStatus(RateCardStatus.ACCEPTED);
        card.setAcceptedAt(now());
        RateCard saved = rateCardRepository.saveAndFlush(card);
        int cardVersion = versionStore.currentVersionNumber(saved.getId());
        versionStore.accept(saved.getId(), onBehalfEvidence(saved, cardVersion, actor));
        // At most one per offer (one live card per offer), so a plain insert: a
        // constraint violation rolls the acceptance back with it.
        outboxRepository.saveAndFlush(outcomeEvents.accepted(saved, cardVersion, saved.getAcceptedAt()));
        record(saved, RateCardEventAction.ACCEPTED_ON_BEHALF, actor,
                "v" + saved.getVersion() + " accepted: " + saved.getBillingType() + " " + saved.getCurrency()
                        + " " + saved.getRate().toPlainString());
        return mapper.toResponse(saved);
    }

    /** Staff record that the candidate asked for changes. */
    @Transactional
    public RateCardResponse requestRevisionOnBehalf(UUID rateCardId, String notes, AuthenticatedUser actor) {
        RateCard card = lockVisible(rateCardId, actor);
        RateCardRules.requireTransition(card.getStatus(), RateCardStatus.REVISION_REQUESTED);
        String trimmed = notes.trim();
        card.setStatus(RateCardStatus.REVISION_REQUESTED);
        card.setRevisionNotes(trimmed);
        RateCard saved = rateCardRepository.saveAndFlush(card);
        versionStore.requestRevision(saved.getId(), trimmed, actor.userId(), blankToNull(actor.username()));
        record(saved, RateCardEventAction.REVISION_REQUESTED_ON_BEHALF, actor, trimmed);
        return mapper.toResponse(saved);
    }

    // ------------------------------------------------------------- helpers

    private RateCard lockVisible(UUID rateCardId, AuthenticatedUser actor) {
        RateCard card = rateCardRepository.findByTenantIdAndIdForUpdate(OfferService.tenantOf(actor), rateCardId)
                .orElseThrow(() -> notFound(rateCardId));
        requireVisible(card, offerOf(card), actor);
        return card;
    }

    /** The offer a legacy card was raised under; empty for a freelancer card raised on the application. */
    private Optional<Offer> offerOf(RateCard card) {
        if (card.getOfferId() == null) {
            return Optional.empty();
        }
        // The foreign key guarantees the row; the tenant filter is defence in depth.
        return Optional.of(offerRepository.findByTenantIdAndId(card.getTenantId(), card.getOfferId())
                .orElseThrow(() -> notFound(card.getId())));
    }

    private static void requireVisible(RateCard card, Optional<Offer> offer, AuthenticatedUser actor) {
        boolean visible = isTenantWide(actor)
                || actor.userId().equals(card.getCreatedByUserId())
                || offer.map(o -> actor.userId().equals(o.getCreatorUserId())).orElse(false);
        if (!visible) {
            throw notFound(card.getId());
        }
    }

    /** What V12 requires of every version a candidate is shown. */
    private static void requireSendable(RateCard card) {
        if (card.getRole() == null) {
            throw new InvalidRateCardRequestException("role is required before a rate card can be sent.");
        }
        if (card.getStartDate() == null) {
            throw new InvalidRateCardRequestException("startDate is required before a rate card can be sent.");
        }
    }

    /**
     * Acceptance recorded by staff, not signed by the candidate. The evidence
     * says so in its own words and version marker, and carries the recording
     * staff member's request IP and user agent, so it can never be mistaken for
     * a candidate e-signature.
     */
    private static RateCardVersionStore.AcceptanceEvidence onBehalfEvidence(RateCard card, int cardVersion,
                                                                            AuthenticatedUser actor) {
        String who = "staff user " + actor.userId()
                + (blankToNull(actor.username()) == null ? "" : " (" + actor.username().trim() + ")");
        String text = "Recorded on the candidate's behalf by " + who + ": the candidate accepted rate card "
                + card.getId() + " version " + cardVersion + " as sent. No candidate e-signature was captured.";
        HttpServletRequest request = currentRequest();
        String ip = request == null ? null : blankToNull(request.getRemoteAddr());
        String userAgent = request == null ? null : blankToNull(request.getHeader("User-Agent"));
        return new RateCardVersionStore.AcceptanceEvidence(
                truncate("On behalf of candidate, recorded by " + who, 255),
                truncate(ip == null ? "unavailable" : ip, 45),
                truncate(userAgent == null ? "unavailable" : userAgent, 1000),
                ON_BEHALF_CONSENT_VERSION,
                text,
                sha256Hex(text));
    }

    private static HttpServletRequest currentRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest() : null;
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String sha256Hex(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static void requireAccepted(Offer offer, String verb) {
        if (offer.getStatus() != OfferStatus.ACCEPTED) {
            throw new RateCardOfferNotEligibleException("Offer " + offer.getId() + " is " + offer.getStatus()
                    + ", not ACCEPTED. A rate card can only be " + verb + " an offer the candidate has accepted.");
        }
    }

    /**
     * @param type            the settled employment type: the offer's for a legacy card (the card
     *                        inherits it, so one hire cannot carry two answers), FREELANCER for a
     *                        card raised on a freelancer application
     * @param defaultCurrency used when no currency is sent; null makes currency required
     * @param typeSource      how the settled type is described in a mismatch message
     */
    private Terms resolveTerms(EmploymentType type, String defaultCurrency, String typeSource,
                               String employmentType, String billingType, String currency,
                               BigDecimal rate, Integer maxHours, String role, String project,
                               LocalDate startDate, LocalDate endDate, String notes) {
        if (employmentType != null && !employmentType.isBlank()) {
            EmploymentType requested = RateCardRules.parseEmploymentType(employmentType);
            if (requested != type) {
                throw new EmploymentTypeMismatchException("employmentType " + requested
                        + " differs from " + typeSource + " " + type + ". A rate card carries "
                        + ("the offer's".equals(typeSource) ? "its offer's" : "its job's") + " employment type.");
            }
        }
        if ((currency == null || currency.isBlank()) && defaultCurrency == null) {
            throw new InvalidRateCardRequestException("currency is required");
        }
        BillingType basis = RateCardRules.parseBillingType(billingType);
        if (blankToNull(role) == null) {
            // V12: every rate_card_versions row names its role (it is part of the terms digest).
            throw new InvalidRateCardRequestException("role is required");
        }
        RateCardRules.validateTerms(type, basis, maxHours, startDate, endDate);
        String code = currency == null || currency.isBlank()
                ? defaultCurrency
                : currency.trim().toUpperCase(Locale.ROOT);
        return new Terms(type, basis, code, rate, maxHours, blankToNull(role), blankToNull(project),
                startDate, endDate, blankToNull(notes));
    }

    private void record(RateCard card, RateCardEventAction action, AuthenticatedUser actor, String detail) {
        eventRepository.save(new RateCardEvent(card, action, actor.userId(), blankToNull(actor.username()), detail));
    }

    private static String describe(RateCard card) {
        return card.getEmploymentType() + " " + card.getBillingType() + " " + card.getCurrency() + " "
                + card.getRate().toPlainString();
    }

    private static boolean isTenantWide(AuthenticatedUser actor) {
        if (actor == null) return false;
        if (actor.userType() != null && (OfferService.TENANT_WIDE_USER_TYPES.contains(actor.userType()) || "RECRUITER".equals(actor.userType()))) return true;
        return actor.permissions() != null && (actor.permissions().contains("ratecard.view") || actor.permissions().contains("ratecard.manage"));
    }

    private static boolean violates(DataIntegrityViolationException exception, String constraintName) {
        String detail = NestedExceptionUtils.getMostSpecificCause(exception).getMessage();
        return detail != null && detail.contains(constraintName);
    }

    private static DuplicateRateCardException duplicateForOffer(UUID offerId, Throwable cause) {
        return duplicate("Offer " + offerId + " already has a rate card. "
                + "Withdraw it before raising another under this offer.", cause);
    }

    private static DuplicateRateCardException duplicateForApplication(UUID applicationId, Throwable cause) {
        return duplicate("Application " + applicationId + " already has a rate card. "
                + "Withdraw it before raising another for this application.", cause);
    }

    private static DuplicateRateCardException duplicateForCandidate(Integer candidateId, Throwable cause) {
        return duplicate("Candidate " + candidateId + " already has a rate card under negotiation. "
                + "It must be accepted or withdrawn before another is raised.", cause);
    }

    private static DuplicateRateCardException duplicate(String message, Throwable cause) {
        return cause == null ? new DuplicateRateCardException(message) : new DuplicateRateCardException(message, cause);
    }

    static RateCardNotFoundException notFound(UUID rateCardId) {
        return new RateCardNotFoundException("Rate card " + rateCardId + " was not found.");
    }

    private static List<String> names(List<BillingType> types) {
        return types.stream().map(Enum::name).toList();
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(OfferService.PROJECT_ZONE);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** Terms validated together, ready to apply. */
    private record Terms(EmploymentType employmentType, BillingType billingType, String currency, BigDecimal rate,
                         Integer maxHours, String role, String project, LocalDate startDate, LocalDate endDate,
                         String notes) {

        void applyTo(RateCard card) {
            card.applyTerms(employmentType, billingType, currency, rate, maxHours, role, project, startDate,
                    endDate, notes);
        }
    }
}
