package com.handigital.talenthiring.offerservice.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.handigital.talenthiring.offerservice.security.ServiceTokenIssuer;
import com.handigital.talenthiring.offerservice.service.RateCardOutcomeEvents;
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
import java.util.regex.Pattern;

/**
 * Delivers one stored offer_outbox event to Application Service: offer
 * outcomes to {@code POST /internal/v1/applications/{applicationId}/offer-outcome},
 * rate-card milestones (Batch 3) to {@code .../hiring-outcome}, each with its
 * own token scope.
 *
 * Authenticates ONLY with a freshly issued Offer Service RS256 service token,
 * bound to the outbox row's own tenant, application and event. It never uses
 * CurrentRequestTokenResolver — no caller, staff or candidate token is ever
 * forwarded — and it sends the stored payload exactly as persisted rather
 * than rebuilding the event.
 *
 * Classifies every response (Phase 10A): 200 applied / alreadyApplied →
 * DELIVERED; 400, 404, 409 → PERMANENT; unreachable, timeout, 5xx, 401, 403
 * and anything unexpected → RETRY. One exception: a hiring-outcome 409
 * RATE_CARD_NOT_SENT (the acceptance got there before its send) → RETRY.
 */
@Component
public class ApplicationOutcomeClient {

    static final String PATH = "/internal/v1/applications/{applicationId}/offer-outcome";
    static final String HIRING_OUTCOME_PATH = "/internal/v1/applications/{applicationId}/hiring-outcome";
    /** The one 409 that is about timing, not the event itself. */
    static final String RETRYABLE_CONFLICT = "RATE_CARD_NOT_SENT";
    static final String CORRELATION_HEADER = "X-Correlation-Id";
    private static final Set<Integer> PERMANENT_STATUSES = Set.of(400, 404, 409);
    private static final Pattern ERROR_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    @JsonIgnoreProperties(ignoreUnknown = true)
    record OutcomeAck(Boolean applied, Boolean alreadyApplied, String applicationStatus) {
    }

    private final RestClient restClient;
    private final ServiceTokenIssuer tokenIssuer;
    private final JsonMapper jsonMapper;

    public ApplicationOutcomeClient(@Qualifier("applicationServiceRestClient") RestClient restClient,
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

        boolean rateCard = RateCardOutcomeEvents.EVENT_TYPES.contains(event.eventType());
        String serviceToken = rateCard
                ? tokenIssuer.issueHiringOutcomeToken(event.tenantId(), event.applicationId(), event.id())
                : tokenIssuer.issueOfferOutcomeToken(event.tenantId(), event.applicationId(), event.id());
        try {
            OutcomeAck ack = restClient.post()
                    .uri(rateCard ? HIRING_OUTCOME_PATH : PATH, event.applicationId())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken)
                    .header(CORRELATION_HEADER, event.id().toString())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(event.payload())
                    .retrieve()
                    .body(OutcomeAck.class);
            if (ack != null && (Boolean.TRUE.equals(ack.applied()) || Boolean.TRUE.equals(ack.alreadyApplied()))) {
                return OutcomeDeliveryResult.delivered();
            }
            return OutcomeDeliveryResult.retry("unexpected 2xx response body");
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            String code = errorCode(exception);
            String error = "HTTP " + status + code;
            if (rateCard && status == 409 && code.equals(" " + RETRYABLE_CONFLICT)) {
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

    private boolean payloadMatchesRow(ClaimedOutboxEvent event) {
        try {
            Map<?, ?> payload = jsonMapper.readValue(event.payload(), Map.class);
            return event.id().toString().equals(String.valueOf(payload.get("eventId")))
                    && event.applicationId().toString().equals(String.valueOf(payload.get("applicationId")))
                    && event.offerId().toString().equals(String.valueOf(payload.get("offerId")))
                    && event.eventType().equals(String.valueOf(payload.get("eventType")));
        } catch (RuntimeException exception) {
            return false;
        }
    }

    /** " OUTCOME_CONFLICT" when the error body carries a well-formed code — nothing else from the body. */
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
