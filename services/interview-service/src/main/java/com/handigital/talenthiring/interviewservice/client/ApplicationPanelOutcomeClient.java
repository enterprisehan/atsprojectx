package com.handigital.talenthiring.interviewservice.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.handigital.talenthiring.interviewservice.security.ServiceTokenIssuer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Delivers one stored interview_outbox event to Application Service's
 * {@code POST /internal/v1/applications/{applicationId}/interview-panel-outcome}.
 *
 * Authenticates ONLY with a freshly issued Interview Service RS256 service token,
 * bound to the outbox row's own tenant, application and event. It never uses
 * CurrentRequestTokenResolver, so no caller's token is ever forwarded, and it
 * sends the stored payload exactly as persisted rather than rebuilding the event.
 *
 * Classifies every response. A 200 counts only if it names this event and
 * application: applied or a replay of this event ID is CONFIRMED, which becomes
 * DELIVERED; already past this step by some other route is SATISFIED_OTHERWISE,
 * which becomes ALREADY_SATISFIED. A 200 about anything else is a RETRY. 400, 404 and 409 are PERMANENT, except 409
 * APPLICATION_NOT_IN_INTERVIEW_STAGE, which is about timing (the application may
 * be on hold) and is a RETRY. Unreachable, timeout, 5xx, 401, 403 and anything
 * unexpected are a RETRY.
 */
@Component
public class ApplicationPanelOutcomeClient {

    static final String PATH = "/internal/v1/applications/{applicationId}/interview-panel-outcome";
    /** The one 409 that is about timing, not the event itself. */
    static final String RETRYABLE_CONFLICT = "APPLICATION_NOT_IN_INTERVIEW_STAGE";
    static final String CORRELATION_HEADER = "X-Correlation-Id";
    private static final Set<Integer> PERMANENT_STATUSES = Set.of(400, 404, 409);
    private static final Pattern ERROR_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    @JsonIgnoreProperties(ignoreUnknown = true)
    record OutcomeAck(Boolean applied, Boolean alreadyApplied, Boolean appliedByThisEvent,
                      UUID eventId, UUID applicationId) {
    }

    private final RestClient restClient;
    private final ServiceTokenIssuer tokenIssuer;
    private final JsonMapper jsonMapper;

    public ApplicationPanelOutcomeClient(@Qualifier("applicationServiceRestClient") RestClient restClient,
                                         ServiceTokenIssuer tokenIssuer,
                                         JsonMapper jsonMapper) {
        this.restClient = restClient;
        this.tokenIssuer = tokenIssuer;
        this.jsonMapper = jsonMapper;
    }

    public OutcomeDeliveryResult deliver(ClaimedOutboxEvent event) {
        // The stored payload must describe its own row; otherwise the event is corrupt.
        if (!payloadMatchesRow(event)) {
            return OutcomeDeliveryResult.permanent("stored payload does not match its outbox row");
        }

        String serviceToken = tokenIssuer.issuePanelOutcomeToken(event.tenantId(), event.applicationId(), event.id());
        try {
            OutcomeAck ack = restClient.post()
                    .uri(PATH, event.applicationId())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken)
                    .header(CORRELATION_HEADER, event.id().toString())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(event.payload())
                    .retrieve()
                    .body(OutcomeAck.class);
            return classify(ack, event);
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            String code = errorCode(exception);
            String error = "HTTP " + status + code;
            if (status == 409 && code.equals(" " + RETRYABLE_CONFLICT)) {
                return OutcomeDeliveryResult.retry(error);
            }
            return PERMANENT_STATUSES.contains(status)
                    ? OutcomeDeliveryResult.permanent(error)
                    : OutcomeDeliveryResult.retry(error);
        } catch (ResourceAccessException exception) {
            return OutcomeDeliveryResult.retry("unreachable or timed out (" + rootCauseType(exception) + ")");
        } catch (RestClientException exception) {
            // A timeout while reading the response body arrives wrapped differently
            // from a connect failure; any I/O root cause means the same thing.
            if (rootCause(exception) instanceof IOException) {
                return OutcomeDeliveryResult.retry("unreachable or timed out (" + rootCauseType(exception) + ")");
            }
            return OutcomeDeliveryResult.retry("unreadable response (" + rootCauseType(exception) + ")");
        }
    }

    private static OutcomeDeliveryResult classify(OutcomeAck ack, ClaimedOutboxEvent event) {
        if (ack == null || !event.id().equals(ack.eventId()) || !event.applicationId().equals(ack.applicationId())) {
            return OutcomeDeliveryResult.retry("2xx response does not name this event and application");
        }
        boolean applied = Boolean.TRUE.equals(ack.applied());
        boolean alreadyApplied = Boolean.TRUE.equals(ack.alreadyApplied());
        if (!applied && !alreadyApplied) {
            return OutcomeDeliveryResult.retry("unexpected 2xx response body");
        }
        return Boolean.TRUE.equals(ack.appliedByThisEvent())
                ? OutcomeDeliveryResult.confirmed(ack.eventId(), ack.applicationId())
                : OutcomeDeliveryResult.satisfiedOtherwise();
    }

    private boolean payloadMatchesRow(ClaimedOutboxEvent event) {
        try {
            Map<?, ?> payload = jsonMapper.readValue(event.payload(), Map.class);
            return event.id().toString().equals(String.valueOf(payload.get("eventId")))
                    && event.applicationId().toString().equals(String.valueOf(payload.get("applicationId")))
                    && event.interviewId().toString().equals(String.valueOf(payload.get("interviewId")))
                    && event.eventType().equals(String.valueOf(payload.get("eventType")));
        } catch (RuntimeException exception) {
            return false;
        }
    }

    /** " EVENT_ID_CONFLICT" when the error body carries a well-formed code, and nothing else from the body. */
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
