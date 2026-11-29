package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.client.CandidateSummary;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferNotificationOutboxEvent;
import com.handigital.talenthiring.offerservice.entity.OfferReviewLinkRef;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.repository.OfferNotificationOutboxRepository;
import com.handigital.talenthiring.offerservice.repository.OfferReviewLinkRefRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Queues the candidate's OFFER_REVIEW_LINK notification for a newly created
 * offer — inside the offer-creation transaction (MANDATORY), so the offer and
 * its notification commit or roll back together. Nothing is sent here.
 *
 * What is written:
 * 1. an opaque review-link reference (offer_review_link_refs) bound to a
 * freshly reserved public-token JTI, which also becomes the offer's
 * current JTI — so the reference names exactly this review-link version;
 * 2. one offer_notification_outbox row whose payload is the Notification
 * intake request: candidate recipient, template variables, and
 * secureLinks.review = {resolver: offer-service, linkRef: <opaque>}.
 * No token is signed, and no URL, JWT, JTI, salary or secret is stored.
 *
 * An offer whose candidate has no usable email address, or whose data would
 * put link material into the payload, is still created — without a
 * notification, and with a warning that names the offer and the reason only.
 */
@Component
public class OfferReviewLinkNotifications {

    private static final Logger log = LoggerFactory.getLogger(OfferReviewLinkNotifications.class);

    public static final String NOTIFICATION_TYPE = OfferNotificationOutboxEvent.OFFER_REVIEW_LINK;
    public static final String RESOLVER = "offer-service";
    public static final String SOURCE_SERVICE = "offer-service";
    public static final String LINK_NAME = "review";
    public static final int EVENT_VERSION = 1;

    /** A conservative subset of what Notification Service's @Email accepts. */
    static final Pattern EMAIL = Pattern.compile(
            "[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"
                    + "(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+");
    static final DateTimeFormatter EXPIRY_DISPLAY = DateTimeFormatter.ofPattern("d MMMM uuuu, h:mm a z",
            Locale.ENGLISH);

    private final OfferReviewLinkRefRepository refRepository;
    private final OfferNotificationOutboxRepository outboxRepository;
    private final JsonMapper jsonMapper;

    public OfferReviewLinkNotifications(OfferReviewLinkRefRepository refRepository,
            OfferNotificationOutboxRepository outboxRepository,
            JsonMapper jsonMapper) {
        this.refRepository = refRepository;
        this.outboxRepository = outboxRepository;
        this.jsonMapper = jsonMapper;
    }

    /**
     * @param offer     the just-saved offer (managed in the current transaction)
     * @param candidate the Candidate Service response offer creation already
     *                  fetched
     * @return the queued event, or empty when this offer gets no notification
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<OfferNotificationOutboxEvent> enqueue(Offer offer, CandidateSummary candidate) {
        String skip = ineligibility(offer, candidate);
        if (skip != null) {
            log.warn("Offer {} created without a review-link notification: {}", offer.getId(), skip);
            return Optional.empty();
        }

        UUID eventId = UUID.randomUUID();
        String linkRef = ReviewLinkReferences.newReference();
        String reservedJti = UUID.randomUUID().toString();
        if (!ReviewLinkReferences.isValid(linkRef)) {
            throw new IllegalStateException("Generated review-link reference is not opaque");
        }

        String payload = jsonMapper.writeValueAsString(payload(eventId, offer, candidate.email().trim(), linkRef));
        String violation = OfferNotificationPayloadGuard.violation(payload, reservedJti);
        if (violation != null) {
            log.warn("Offer {} created without a review-link notification: payload {}", offer.getId(), violation);
            return Optional.empty();
        }

        // The reference names this exact review-link version: its reserved JTI is now
        // the offer's current one.
        offer.setPublicTokenJti(reservedJti);
        refRepository
                .saveAndFlush(OfferReviewLinkRef.reserve(offer.getTenantId(), offer.getId(), linkRef, reservedJti));
        OfferNotificationOutboxEvent event = outboxRepository.saveAndFlush(OfferNotificationOutboxEvent.offerReviewLink(
                eventId, offer, EVENT_VERSION, linkRef, payload, OffsetDateTime.now()));

        log.info("Offer {} review-link notification {} queued", offer.getId(), eventId);
        return Optional.of(event);
    }

    /**
     * The Notification intake request body — POST /internal/v1/notifications —
     * exactly as it will be sent.
     */
    private static Map<String, Object> payload(UUID eventId, Offer offer, String email, String linkRef) {
        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("type", OfferNotificationOutboxEvent.RECIPIENT_CANDIDATE);
        recipient.put("id", String.valueOf(offer.getCandidateId()));
        recipient.put("email", email);
        recipient.put("name", offer.getCandidateName());

        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("candidateName", offer.getCandidateName());
        variables.put("jobTitle", offer.getJobTitle());
        variables.put("offerExpiresAt", offer.getExpiresAt()
                .atZoneSameInstant(OfferService.PROJECT_ZONE).format(EXPIRY_DISPLAY));

        Map<String, Object> review = new LinkedHashMap<>();
        review.put("resolver", RESOLVER);
        review.put("linkRef", linkRef);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", eventId.toString());
        body.put("sourceService", SOURCE_SERVICE);
        body.put("notificationType", NOTIFICATION_TYPE);
        body.put("recipient", recipient);
        body.put("variables", variables);
        body.put("secureLinks", Map.of(LINK_NAME, review));
        body.put("correlationId", offer.getId().toString());
        body.put("occurredAt", offer.getCreatedAt().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        return body;
    }

    /**
     * Why this offer cannot have a review-link notification, or null. Never
     * includes the data itself.
     */
    static String ineligibility(Offer offer, CandidateSummary candidate) {
        if (offer.getId() == null || offer.getCreatedAt() == null) {
            return "offer is not saved";
        }
        if (offer.getStatus() != OfferStatus.PENDING) {
            return "offer is not PENDING";
        }
        if (offer.getExpiresAt() == null || !offer.getExpiresAt().isAfter(OffsetDateTime.now())) {
            return "offer has no future expiry";
        }
        if (candidate == null || !offer.getCandidateId().equals(candidate.candidateId())) {
            return "candidate does not match the offer";
        }
        String email = candidate.email() == null ? null : candidate.email().trim();
        if (email == null || email.isEmpty()) {
            return "candidate has no email address";
        }
        if (email.length() > 320 || !EMAIL.matcher(email).matches()) {
            return "candidate email address is not valid";
        }
        return null;
    }
}
