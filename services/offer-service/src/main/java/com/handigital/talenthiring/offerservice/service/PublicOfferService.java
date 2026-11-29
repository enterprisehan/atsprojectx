package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.dto.OfferPublicLinkResponse;
import com.handigital.talenthiring.offerservice.dto.PublicOfferRespondRequest;
import com.handigital.talenthiring.offerservice.dto.PublicOfferReviewResponse;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.exception.InvalidOfferDecisionException;
import com.handigital.talenthiring.offerservice.exception.InvalidPublicTokenException;
import com.handigital.talenthiring.offerservice.exception.OfferAlreadyRespondedException;
import com.handigital.talenthiring.offerservice.exception.OfferExpiredException;
import com.handigital.talenthiring.offerservice.exception.OfferNotPendingException;
import com.handigital.talenthiring.offerservice.exception.OfferWithdrawnException;
import com.handigital.talenthiring.offerservice.repository.OfferOutboxRepository;
import com.handigital.talenthiring.offerservice.repository.OfferRepository;
import com.handigital.talenthiring.offerservice.security.AuthenticatedUser;
import com.handigital.talenthiring.offerservice.security.PublicOfferTokenService;
import com.handigital.talenthiring.offerservice.security.PublicOfferTokenService.IssuedToken;
import com.handigital.talenthiring.offerservice.security.PublicOfferTokenService.VerifiedToken;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

/**
 * The candidate-facing side of an offer: issuing the review link (staff), and
 * reviewing / answering it (candidate, no staff JWT).
 *
 * The public side trusts nothing from the request except the token. A token
 * is honoured only if it verifies AND its JTI is the offer's stored
 * public_token_jti in the token's tenant AND that row is the token's offer —
 * so a forged, replaced or cross-tenant token gets the same generic error.
 *
 * Application status is not touched here. A successful answer also writes
 * one outbox event in the same transaction; delivering it to Application
 * Service is a separate, later step — no other service is called here.
 */
@Service
public class PublicOfferService {

    static final String REVIEW_PATH = "/offers/review";

    private final OfferRepository offerRepository;
    private final OfferOutboxRepository outboxRepository;
    private final OfferOutcomeEvents outcomeEvents;
    private final PublicOfferTokenService tokenService;
    private final String frontendBaseUrl;

    public PublicOfferService(OfferRepository offerRepository,
            OfferOutboxRepository outboxRepository,
            OfferOutcomeEvents outcomeEvents,
            PublicOfferTokenService tokenService,
            @Value("${frontend.base-url}") String frontendBaseUrl) {
        this.offerRepository = offerRepository;
        this.outboxRepository = outboxRepository;
        this.outcomeEvents = outcomeEvents;
        this.tokenService = tokenService;
        this.frontendBaseUrl = frontendBaseUrl.endsWith("/")
                ? frontendBaseUrl.substring(0, frontendBaseUrl.length() - 1)
                : frontendBaseUrl;
    }

    /**
     * Issues the candidate's review link for a PENDING, unexpired offer. A new
     * JTI is stored each time, so the previous link stops working.
     */
    @Transactional
    public OfferPublicLinkResponse issueLink(UUID offerId, AuthenticatedUser actor) {
        Offer offer = offerRepository.findByTenantIdAndIdForUpdate(OfferService.tenantOf(actor), offerId)
                .filter(found -> OfferService.canSee(found, actor))
                .orElseThrow(() -> OfferService.notFound(offerId));

        if (offer.getStatus() != OfferStatus.PENDING) {
            throw new OfferNotPendingException(
                    "A review link can only be issued for a PENDING offer; this offer is " + offer.getStatus() + ".");
        }
        if (isExpired(offer)) {
            throw new OfferExpiredException("This offer has expired; a review link cannot be issued for it.");
        }

        IssuedToken issued = tokenService.issue(offer.getId(), offer.getTenantId());
        offer.setPublicTokenJti(issued.jti());
        offerRepository.saveAndFlush(offer);

        String reviewUrl = frontendBaseUrl + REVIEW_PATH + "?token="
                + URLEncoder.encode(issued.token(), StandardCharsets.UTF_8);
        return new OfferPublicLinkResponse(offer.getId(), reviewUrl,
                issued.expiresAt().atZone(OfferService.PROJECT_ZONE).toOffsetDateTime());
    }

    /**
     * A withdrawn offer is not shown (410). Accepted / declined / expired
     * offers stay viewable but are not actionable.
     */
    @Transactional(readOnly = true)
    public PublicOfferReviewResponse review(String token) {
        VerifiedToken verified = tokenService.verify(token);
        Offer offer = currentOffer(verified, offerRepository.findByTenantIdAndPublicTokenJti(
                verified.tenantId(), verified.jti()));

        if (offer.getStatus() == OfferStatus.WITHDRAWN) {
            throw withdrawn();
        }
        return toReview(offer);
    }

    /**
     * PENDING -> ACCEPTED or DECLINED. The row lock serialises concurrent
     * answers: the first wins, the rest see a non-PENDING offer and get 409.
     *
     * The status change and its outbox event commit in this one transaction:
     * both or neither. Nothing here waits on Application Service.
     */
    @Transactional
    public PublicOfferReviewResponse respond(PublicOfferRespondRequest request) {
        String token = request == null ? null : request.getToken();
        VerifiedToken verified = tokenService.verify(token);
        OfferStatus target = parseDecision(request.getDecision());

        Offer offer = currentOffer(verified, offerRepository.findByTenantIdAndPublicTokenJtiForUpdate(
                verified.tenantId(), verified.jti()));

        switch (offer.getStatus()) {
            case WITHDRAWN -> throw withdrawn();
            case ACCEPTED, DECLINED -> throw new OfferAlreadyRespondedException(
                    "You have already " + offer.getStatus().name().toLowerCase() + " this offer.");
            case PENDING -> {
                // Checked below.
            }
        }
        if (isExpired(offer)) {
            throw new OfferExpiredException("This offer has expired and can no longer be accepted or declined.");
        }

        OfferStatusTransitions.require(offer.getStatus(), target);
        // Microseconds — PostgreSQL's precision — so accepted_at/declined_at and
        // the outbox event's occurredAt are exactly the same instant.
        OffsetDateTime now = OffsetDateTime.now(OfferService.PROJECT_ZONE).truncatedTo(ChronoUnit.MICROS);
        offer.setStatus(target);
        if (target == OfferStatus.ACCEPTED) {
            offer.setAcceptedAt(now);
        } else {
            offer.setDeclinedAt(now);
        }
        Offer saved = offerRepository.saveAndFlush(offer);
        outboxRepository.saveAndFlush(outcomeEvents.outcomeOf(saved, now));
        return toReview(saved);
    }

    /**
     * The stored JTI must still be this exact offer's — anything else is a generic
     * invalid link.
     */
    private static Offer currentOffer(VerifiedToken verified, Optional<Offer> byJti) {
        return byJti
                .filter(offer -> offer.getId().equals(verified.offerId()))
                .filter(offer -> offer.getTenantId().equals(verified.tenantId()))
                .orElseThrow(() -> new InvalidPublicTokenException("This offer link is invalid or has been replaced."));
    }

    private static OfferStatus parseDecision(String decision) {
        if (decision != null) {
            switch (decision.trim()) {
                case "ACCEPT" -> {
                    return OfferStatus.ACCEPTED;
                }
                case "DECLINE" -> {
                    return OfferStatus.DECLINED;
                }
                default -> {
                    // Falls through to the error below.
                }
            }
        }
        throw new InvalidOfferDecisionException("decision must be ACCEPT or DECLINE.");
    }

    private static boolean isExpired(Offer offer) {
        return offer.getExpiresAt() != null
                && !OffsetDateTime.now(OfferService.PROJECT_ZONE).isBefore(offer.getExpiresAt());
    }

    private static OfferWithdrawnException withdrawn() {
        return new OfferWithdrawnException("This offer has been withdrawn.");
    }

    private static PublicOfferReviewResponse toReview(Offer offer) {
        boolean expired = isExpired(offer);
        return new PublicOfferReviewResponse(
                offer.getCandidateName(),
                offer.getJobTitle(),
                offer.getEmploymentType(),
                offer.getSalary(),
                offer.getCurrency(),
                offer.getStatus(),
                offer.getExpiresAt(),
                expired,
                offer.getStatus() == OfferStatus.PENDING && !expired,
                offer.getAcceptedAt(),
                offer.getDeclinedAt(),
                offer.getCreatedAt());
    }
}
