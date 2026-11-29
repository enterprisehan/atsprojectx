package com.handigital.talenthiring.authservice.client;

import com.handigital.talenthiring.authservice.security.ServiceTokenIssuer;
import com.handigital.talenthiring.authservice.service.CandidateActivationNotifications;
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
 * Hands one stored activation notification to Notification Service:
 * {@code POST /internal/v1/notifications} — the same client contract as
 * offer-service's NotificationServiceClient.
 *
 * Authenticates ONLY with a fresh Auth service token bound to the row's own
 * tenant and event ID; no user, staff or candidate token is ever forwarded and
 * no tenant header is sent. The stored payload is sent exactly as persisted,
 * so every retry carries the same eventId and linkRef.
 *
 * 202 / 200 → DELIVERED; 400, 404, 409, 415 → PERMANENT; 401/403, 5xx,
 * unreachable, timeout → RETRY under the relay's bounded backoff. Response
 * bodies are never kept — at most a well-formed error code.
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
        if (!CandidateActivationNotifications.SOURCE_SERVICE.equals(payload.get("sourceService"))
                || !event.notificationType().equals(String.valueOf(payload.get("notificationType")))) {
            return "source or type does not match its outbox row";
        }
        if (!(payload.get("secureLinks") instanceof Map<?, ?> links) || links.size() != 1
                || !(links.get(CandidateActivationNotifications.LINK_NAME) instanceof Map<?, ?> link) || link.size() != 2
                || !CandidateActivationNotifications.RESOLVER.equals(link.get("resolver"))
                || !event.linkRef().equals(link.get("linkRef"))) {
            return "secure link does not match its outbox row";
        }
        String text = event.payload();
        if (text.contains("://") || text.toLowerCase(java.util.Locale.ROOT).contains("bearer ")) {
            return "contains link material";
        }
        return null;
    }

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
