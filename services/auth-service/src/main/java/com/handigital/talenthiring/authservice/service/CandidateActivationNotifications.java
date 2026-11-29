package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.entity.CandidateActivationOutboxEvent;
import com.handigital.talenthiring.authservice.entity.CandidateActivationToken;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.exception.BadRequestException;
import com.handigital.talenthiring.authservice.repository.CandidateActivationOutboxRepository;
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
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Queues the CANDIDATE_ACTIVATION notification for a freshly issued activation
 * token — inside the provisioning transaction (MANDATORY), so the account, the
 * token and its notification commit or roll back together. Nothing is sent
 * here: the relay delivers it, and Notification Service obtains the link from
 * Auth at delivery time.
 *
 * The payload is the Notification intake request: candidate recipient, two
 * display variables and secureLinks.activation = {resolver: auth-service,
 * linkRef: <opaque>}. It never holds the raw token, its hash, its seed or a
 * URL; a payload that would is refused and the whole provisioning rolls back,
 * so a token never exists without its notification.
 */
@Component
public class CandidateActivationNotifications {

    private static final Logger log = LoggerFactory.getLogger(CandidateActivationNotifications.class);

    public static final String NOTIFICATION_TYPE = CandidateActivationOutboxEvent.CANDIDATE_ACTIVATION;
    public static final String SOURCE_SERVICE = "auth-service";
    public static final String RESOLVER = "auth-service";
    public static final String LINK_NAME = "activation";
    public static final String RECIPIENT_CANDIDATE = "CANDIDATE";
    public static final int EVENT_VERSION = 1;

    private static final Pattern COMPACT_JWT = Pattern.compile("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.");
    private static final Pattern TOKEN_PARAMETER = Pattern.compile("[?&](token|access_token|jwt|jti)=", Pattern.CASE_INSENSITIVE);

    private final CandidateActivationOutboxRepository outboxRepository;
    private final JsonMapper jsonMapper;

    public CandidateActivationNotifications(CandidateActivationOutboxRepository outboxRepository, JsonMapper jsonMapper) {
        this.outboxRepository = outboxRepository;
        this.jsonMapper = jsonMapper;
    }

    /**
     * @param account      the CANDIDATE account the token was issued for (bound to a candidate)
     * @param token        the just-saved token, carrying its seed and link reference
     * @param rawToken     the token itself, passed only so the payload can be proven free of it
     * @param expiryHours  the token's lifetime, shown in the email
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public CandidateActivationOutboxEvent enqueue(User account, CandidateActivationToken token, String rawToken,
                                                  long expiryHours) {
        if (account.getCandidateId() == null || token.getLinkRef() == null || token.getId() == null) {
            throw new IllegalStateException("An activation notification needs a bound candidate and a linkable token");
        }

        UUID eventId = UUID.randomUUID();
        String payload = jsonMapper.writeValueAsString(payload(eventId, account, token, expiryHours));
        String violation = violation(payload, rawToken, token);
        if (violation != null) {
            log.warn("Activation notification refused for userId={} tenant={}: payload {}",
                    account.getId(), token.getTenantId(), violation);
            throw new BadRequestException("The candidate's details cannot be used in an activation email.");
        }

        CandidateActivationOutboxEvent event = outboxRepository.saveAndFlush(CandidateActivationOutboxEvent.queue(
                eventId, token, account.getCandidateId(), EVENT_VERSION, payload, OffsetDateTime.now()));
        log.info("Candidate activation notification {} queued (userId={}, tenant={})",
                eventId, account.getId(), token.getTenantId());
        return event;
    }

    /** The Notification intake body — POST /internal/v1/notifications — exactly as it will be sent. */
    private static Map<String, Object> payload(UUID eventId, User account, CandidateActivationToken token,
                                               long expiryHours) {
        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("type", RECIPIENT_CANDIDATE);
        recipient.put("id", String.valueOf(account.getCandidateId()));
        recipient.put("email", account.getEmail());
        recipient.put("name", account.getName());

        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("candidateName", account.getName());
        variables.put("activationExpiry", expiryHours == 1 ? "1 hour" : expiryHours + " hours");

        Map<String, Object> activation = new LinkedHashMap<>();
        activation.put("resolver", RESOLVER);
        activation.put("linkRef", token.getLinkRef());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", eventId.toString());
        body.put("sourceService", SOURCE_SERVICE);
        body.put("notificationType", NOTIFICATION_TYPE);
        body.put("recipient", recipient);
        body.put("variables", variables);
        body.put("secureLinks", Map.of(LINK_NAME, activation));
        body.put("correlationId", "candidate-account-" + account.getId());
        body.put("occurredAt", token.getCreatedAt().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        return body;
    }

    /** Why the payload must not be stored, or null. Never echoes content. */
    static String violation(String payload, String rawToken, CandidateActivationToken token) {
        if (payload.contains("://")) {
            return "contains a URL";
        }
        if (COMPACT_JWT.matcher(payload).find()) {
            return "contains a token";
        }
        if (TOKEN_PARAMETER.matcher(payload).find()) {
            return "contains a token parameter";
        }
        if (payload.toLowerCase(Locale.ROOT).contains("bearer ")) {
            return "contains a bearer value";
        }
        if (rawToken != null && payload.contains(rawToken)) {
            return "contains the activation token";
        }
        if (token.getTokenHash() != null && payload.contains(token.getTokenHash())) {
            return "contains the activation token hash";
        }
        if (token.getTokenSeed() != null && payload.contains(token.getTokenSeed())) {
            return "contains the activation token seed";
        }
        return null;
    }
}
