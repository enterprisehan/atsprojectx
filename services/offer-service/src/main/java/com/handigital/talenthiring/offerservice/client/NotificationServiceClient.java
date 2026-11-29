package com.handigital.talenthiring.offerservice.client;

import com.handigital.talenthiring.offerservice.security.ServiceTokenIssuer;
import com.handigital.talenthiring.offerservice.service.OfferNotificationPayloadGuard;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Delivers one stored notification event to Notification Service:
 * {@code POST /internal/v1/notifications}.
 *
 * Authenticates ONLY with a freshly issued Offer Service RS256 service token
 * (ServiceTokenIssuer.issueNotificationToken) bound to the outbox row's own
 * tenant and event ID — the same event ID as the body's eventId. No caller,
 * staff or candidate token is ever forwarded; no X-Tenant header is sent (the
 * tenant travels in the token only). The stored payload is sent exactly as
 * persisted, so every retry carries the same eventId, linkRef and content —
 * and only the opaque linkRef: the review link is never resolved here.
 *
 * Classifies every response: 202 accepted / 200 already accepted → DELIVERED;
 * 400, 404, 409, 415 → PERMANENT; 401/403 (authentication or authorization
 * misconfiguration), 5xx, unreachable, timeout and anything unexpected →
 * RETRY under the relay's bounded backoff. Response bodies are never kept —
 * at most a well-formed error code.
 */
@Component
public class NotificationServiceClient {

    public static final String PATH = "/internal/v1/notifications";

    private static final Set<Integer> PERMANENT_STATUSES = Set.of(400, 404, 409, 415);
    private static final Set<Integer> AUTH_STATUSES = Set.of(401, 403);
    private static final Set<String> CONTRACT_FIELDS = Set.of("eventId", "sourceService", "notificationType",
            "templateVersion", "recipient", "variables", "secureLinks", "correlationId", "occurredAt");
    private static final Pattern ERROR_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    private final RestClient restClient;
    private final ServiceTokenIssuer tokenIssuer;
    private final JsonMapper jsonMapper;

    public NotificationServiceClient(@Qualifier("notificationServiceRestClient") RestClient restClient,
                                     ServiceTokenIssuer tokenIssuer,
                                     JsonMapper jsonMapper) {
        this.restClient = restClient;
        this.tokenIssuer = tokenIssuer;
        this.jsonMapper = jsonMapper;
    }

    public NotificationDeliveryResult deliver(ClaimedNotificationEvent event) {
        // The stored payload must describe its own row and carry nothing but the intake contract.
        String mismatch = contractViolation(event);
        if (mismatch != null) {
            return NotificationDeliveryResult.permanent("stored payload " + mismatch);
        }

        String serviceToken = tokenIssuer.issueNotificationToken(event.tenantId(), event.id());
        try {
            ResponseEntity<Void> response = restClient.post()
                    .uri(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(event.payload())
                    .retrieve()
                    .toBodilessEntity();
            int status = response.getStatusCode().value();
            if (status == 202 || status == 200) {
                return NotificationDeliveryResult.delivered();
            }
            return NotificationDeliveryResult.retry("unexpected HTTP " + status);
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            String error = "HTTP " + status + errorCode(exception);
            if (PERMANENT_STATUSES.contains(status)) {
                return NotificationDeliveryResult.permanent(error);
            }
            if (AUTH_STATUSES.contains(status)) {
                return NotificationDeliveryResult.retry(error + " (service-token authentication/authorization failure)");
            }
            return NotificationDeliveryResult.retry(error);
        } catch (ResourceAccessException exception) {
            return NotificationDeliveryResult.retry("unreachable or timed out (" + rootCauseType(exception) + ")");
        } catch (RestClientException exception) {
            if (rootCause(exception) instanceof IOException) {
                return NotificationDeliveryResult.retry("unreachable or timed out (" + rootCauseType(exception) + ")");
            }
            return NotificationDeliveryResult.retry("unreadable response (" + rootCauseType(exception) + ")");
        }
    }

    /** Why the stored payload must not be sent, or null. Never echoes payload content. */
    private String contractViolation(ClaimedNotificationEvent event) {
        Map<?, ?> payload;
        try {
            payload = jsonMapper.readValue(event.payload(), Map.class);
        } catch (RuntimeException exception) {
            return "is not valid JSON";
        }
        if (!CONTRACT_FIELDS.containsAll(payload.keySet())) {
            return "has fields outside the Notification intake contract";
        }
        if (!event.id().toString().equals(String.valueOf(payload.get("eventId")))) {
            return "eventId does not match its outbox row";
        }
        if (!"offer-service".equals(payload.get("sourceService"))
                || !event.notificationType().equals(String.valueOf(payload.get("notificationType")))) {
            return "source or type does not match its outbox row";
        }
        if (!(payload.get("secureLinks") instanceof Map<?, ?> links) || links.size() != 1
                || !(links.get("review") instanceof Map<?, ?> review) || review.size() != 2
                || !"offer-service".equals(review.get("resolver"))
                || !event.linkRef().equals(review.get("linkRef"))) {
            return "secure link does not match its outbox row";
        }
        String violation = OfferNotificationPayloadGuard.violation(event.payload(), null);
        return violation == null ? null : violation;
    }

    /** " NOTIFICATION_IDEMPOTENCY_CONFLICT" when the error body carries a well-formed code — nothing else from the body. */
    private String errorCode(RestClientResponseException exception) {
        try {
            Object code = jsonMapper.readValue(exception.getResponseBodyAsString(), Map.class).get("error");
            return code instanceof String text && ERROR_CODE.matcher(text).matches() ? " " + text : "";
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private static String rootCauseType(Throwable throwable) {
        return rootCause(throwable).getClass().getSimpleName();
    }

    private static Throwable rootCause(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root;
    }
}
