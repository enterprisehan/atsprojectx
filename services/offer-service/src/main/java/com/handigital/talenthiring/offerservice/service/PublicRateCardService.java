package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.dto.PublicRateCardRespondRequest;
import com.handigital.talenthiring.offerservice.dto.PublicRateCardReviewResponse;
import com.handigital.talenthiring.offerservice.entity.RateCard;
import com.handigital.talenthiring.offerservice.entity.RateCardEvent;
import com.handigital.talenthiring.offerservice.entity.RateCardEventAction;
import com.handigital.talenthiring.offerservice.entity.RateCardStatus;
import com.handigital.talenthiring.offerservice.exception.InvalidPublicTokenException;
import com.handigital.talenthiring.offerservice.exception.InvalidRateCardRequestException;
import com.handigital.talenthiring.offerservice.exception.RateCardAlreadyRespondedException;
import com.handigital.talenthiring.offerservice.exception.RateCardExpiredException;
import com.handigital.talenthiring.offerservice.exception.RateCardNotSentException;
import com.handigital.talenthiring.offerservice.exception.RateCardWithdrawnException;
import com.handigital.talenthiring.offerservice.repository.OfferOutboxRepository;
import com.handigital.talenthiring.offerservice.repository.RateCardEventRepository;
import com.handigital.talenthiring.offerservice.repository.RateCardRepository;
import com.handigital.talenthiring.offerservice.repository.RateCardVersionStore;
import com.handigital.talenthiring.offerservice.security.PublicRateCardTokenService;
import com.handigital.talenthiring.offerservice.security.PublicRateCardTokenService.VerifiedToken;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Public candidate-facing service for reviewing and answering rate cards.
 *
 * All operations trust only the cryptographic public review token. Cross-tenant
 * access or forged tokens fail with generic token errors.
 */
@Service
public class PublicRateCardService {

    private static final String CONSENT_VERSION = "1.0";

    private final RateCardRepository rateCardRepository;
    private final RateCardVersionStore versionStore;
    private final OfferOutboxRepository outboxRepository;
    private final RateCardOutcomeEvents outcomeEvents;
    private final RateCardEventRepository eventRepository;
    private final PublicRateCardTokenService tokenService;

    public PublicRateCardService(
            RateCardRepository rateCardRepository,
            RateCardVersionStore versionStore,
            OfferOutboxRepository outboxRepository,
            RateCardOutcomeEvents outcomeEvents,
            RateCardEventRepository eventRepository,
            PublicRateCardTokenService tokenService) {
        this.rateCardRepository = rateCardRepository;
        this.versionStore = versionStore;
        this.outboxRepository = outboxRepository;
        this.outcomeEvents = outcomeEvents;
        this.eventRepository = eventRepository;
        this.tokenService = tokenService;
    }

    @Transactional(readOnly = true)
    public PublicRateCardReviewResponse review(String token) {
        VerifiedToken verified = tokenService.verify(token);
        RateCard card = currentRateCard(verified);
        RateCardVersionStore.VersionTokenInfo tokenInfo = requireMatchingTokenInfo(card, verified);

        if (card.getStatus() == RateCardStatus.WITHDRAWN) {
            throw new RateCardWithdrawnException("This rate card has been withdrawn.");
        }
        return toReview(card, tokenInfo);
    }

    @Transactional
    public PublicRateCardReviewResponse respond(PublicRateCardRespondRequest request, HttpServletRequest httpRequest) {
        if (request == null) {
            throw new InvalidRateCardRequestException("Request body cannot be null.");
        }
        VerifiedToken verified = tokenService.verify(request.getToken());
        RateCard card = currentRateCardForUpdate(verified);
        RateCardVersionStore.VersionTokenInfo tokenInfo = requireMatchingTokenInfo(card, verified);

        switch (card.getStatus()) {
            case WITHDRAWN -> throw new RateCardWithdrawnException("This rate card has been withdrawn.");
            case ACCEPTED -> throw new RateCardAlreadyRespondedException("You have already accepted this rate card.");
            case REVISION_REQUESTED -> throw new RateCardAlreadyRespondedException("You have already requested a revision for this rate card.");
            case DRAFT -> throw new RateCardNotSentException("This rate card is not open for response.");
            case SENT -> {
                // Open for response.
            }
        }

        if (isExpired(tokenInfo)) {
            throw new RateCardExpiredException("This rate card link has expired and can no longer be accepted or revised.");
        }

        String decision = request.getDecision() == null ? "" : request.getDecision().trim();
        if ("ACCEPT".equalsIgnoreCase(decision)) {
            String signatureName = request.getSignatureName();
            if (signatureName == null || signatureName.trim().length() < 2) {
                throw new InvalidRateCardRequestException("Full legal name is required as electronic signature.");
            }
            RateCardRules.requireTransition(card.getStatus(), RateCardStatus.ACCEPTED);

            String ip = httpRequest == null ? null : blankToNull(httpRequest.getRemoteAddr());
            String ua = httpRequest == null ? null : blankToNull(httpRequest.getHeader("User-Agent"));

            OffsetDateTime now = OffsetDateTime.now(OfferService.PROJECT_ZONE).truncatedTo(ChronoUnit.MICROS);
            card.setStatus(RateCardStatus.ACCEPTED);
            card.setAcceptedAt(now);
            RateCard saved = rateCardRepository.saveAndFlush(card);

            int cardVersion = versionStore.currentVersionNumber(saved.getId());
            String consentText = "Candidate " + signatureName.trim() + " accepted rate card "
                    + saved.getId() + " version " + cardVersion + " commercial terms: "
                    + saved.getBillingType() + " " + saved.getCurrency() + " " + saved.getRate().toPlainString() + ".";
            String consentDigest = sha256Hex(consentText);

            RateCardVersionStore.AcceptanceEvidence evidence = new RateCardVersionStore.AcceptanceEvidence(
                    truncate(signatureName.trim(), 255),
                    truncate(ip == null ? "unavailable" : ip, 45),
                    truncate(ua == null ? "unavailable" : ua, 1000),
                    CONSENT_VERSION,
                    consentText,
                    consentDigest);

            versionStore.accept(saved.getId(), evidence);
            outboxRepository.saveAndFlush(outcomeEvents.accepted(saved, cardVersion, now));
            recordEvent(saved, RateCardEventAction.ACCEPTED_ON_BEHALF,
                    "Candidate " + signatureName.trim() + " accepted terms for version " + cardVersion);

            return toReview(saved, tokenInfo);

        } else if ("REQUEST_REVISION".equalsIgnoreCase(decision)) {
            String notes = request.getNotes();
            if (notes == null || notes.trim().isEmpty()) {
                throw new InvalidRateCardRequestException("Please describe what changes you are requesting.");
            }
            RateCardRules.requireTransition(card.getStatus(), RateCardStatus.REVISION_REQUESTED);

            String trimmed = notes.trim();
            card.setStatus(RateCardStatus.REVISION_REQUESTED);
            card.setRevisionNotes(trimmed);
            RateCard saved = rateCardRepository.saveAndFlush(card);

            versionStore.requestRevision(saved.getId(), trimmed, null, "Candidate");
            recordEvent(saved, RateCardEventAction.REVISION_REQUESTED_ON_BEHALF, trimmed);

            return toReview(saved, tokenInfo);
        }

        throw new InvalidRateCardRequestException("decision must be ACCEPT or REQUEST_REVISION.");
    }

    private RateCard currentRateCard(VerifiedToken verified) {
        return rateCardRepository.findByTenantIdAndId(verified.tenantId(), verified.rateCardId())
                .orElseThrow(() -> new InvalidPublicTokenException("This rate card link is invalid or has been replaced."));
    }

    private RateCard currentRateCardForUpdate(VerifiedToken verified) {
        return rateCardRepository.findByTenantIdAndIdForUpdate(verified.tenantId(), verified.rateCardId())
                .orElseThrow(() -> new InvalidPublicTokenException("This rate card link is invalid or has been replaced."));
    }

    private RateCardVersionStore.VersionTokenInfo requireMatchingTokenInfo(RateCard card, VerifiedToken verified) {
        return versionStore.findCurrentVersionTokenInfo(card.getId(), card.getTenantId())
                .filter(info -> info.versionNumber() == verified.version())
                .filter(info -> verified.jti().equals(info.tokenJti()))
                .orElseThrow(() -> new InvalidPublicTokenException("This rate card link is invalid or has been replaced."));
    }

    private static boolean isExpired(RateCardVersionStore.VersionTokenInfo tokenInfo) {
        return tokenInfo.tokenExpiresAt() != null
                && !OffsetDateTime.now(OfferService.PROJECT_ZONE).isBefore(tokenInfo.tokenExpiresAt());
    }

    private static PublicRateCardReviewResponse toReview(RateCard card, RateCardVersionStore.VersionTokenInfo tokenInfo) {
        boolean expired = isExpired(tokenInfo);
        boolean actionable = card.getStatus() == RateCardStatus.SENT && !expired;
        return new PublicRateCardReviewResponse(
                card.getRole(),
                card.getProject(),
                card.getEmploymentType(),
                card.getBillingType(),
                card.getCurrency(),
                card.getRate(),
                card.getStartDate(),
                card.getEndDate(),
                card.getMaxHours(),
                card.getNotes(),
                card.getStatus(),
                card.getVersion(),
                tokenInfo.tokenExpiresAt(),
                expired,
                actionable,
                card.getAcceptedAt(),
                card.getRevisionNotes(),
                card.getWithdrawnReason(),
                card.getCreatedAt());
    }

    private void recordEvent(RateCard card, RateCardEventAction action, String detail) {
        RateCardEvent event = new RateCardEvent(
                card,
                action,
                null,
                "Candidate",
                truncate(detail, 2000));
        eventRepository.save(event);
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }
}
