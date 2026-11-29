package com.handigital.talenthiring.applicationservice.client;

import com.handigital.talenthiring.applicationservice.security.ServiceTokenIssuer;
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One candidate-account provisioning attempt, in two service-to-service calls,
 * each authenticated ONLY with a fresh Application Service token bound to the
 * outbox row's tenant and event ID (no staff, candidate or caller token; no
 * tenant header):
 *
 *   1. candidate-service GET /internal/v1/candidates/{id}/account-contact —
 *      the candidate's CURRENT name and email (never stored by this service);
 *   2. auth-service POST /internal/v1/candidate-accounts/provision with
 *      {eventId, candidateId, email, name} — idempotent on eventId.
 *
 * Classification (the relay retries RETRY under bounded backoff only):
 *   RETRY      unreachable, timeout, 5xx, 401/403 (service-token
 *              misconfiguration — retried, never in a tight loop), 429,
 *              409 DATA_INTEGRITY_VIOLATION (a write race)
 *   PERMANENT  candidate not found / other tenant (404), any 409 business
 *              conflict (staff account, identity already linked, event reused),
 *              400/422 invalid request, 403 TENANT_MISMATCH
 *   DELIVERED  200 from auth-service — including "already provisioned"
 *              outcomes and replays, which are success.
 *
 * Nothing it handles is logged; the returned safeError holds only the step,
 * an HTTP status, a well-formed error code or an exception type.
 */
@Component
public class CandidateAccountProvisioningClient {

    public static final String CONTACT_PATH = "/internal/v1/candidates/{candidateId}/account-contact";
    public static final String PROVISION_PATH = "/internal/v1/candidate-accounts/provision";

    private static final Set<Integer> PERMANENT_STATUSES = Set.of(400, 404, 409, 410, 415, 422);
    private static final Set<String> RETRYABLE_ERROR_CODES = Set.of("DATA_INTEGRITY_VIOLATION");
    private static final Pattern ERROR_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    /** A candidate's account contact, held only for the duration of one attempt. */
    public record Contact(Integer candidateId, String name, String email) {

        @Override
        public String toString() {
            return "Contact[candidateId=" + candidateId + ", name and email redacted]";
        }
    }

    private final RestClient candidateClient;
    private final RestClient authClient;
    private final ServiceTokenIssuer tokenIssuer;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    public CandidateAccountProvisioningClient(
            @Qualifier("provisioningCandidateServiceRestClient") RestClient candidateClient,
            @Qualifier("provisioningAuthServiceRestClient") RestClient authClient,
            ServiceTokenIssuer tokenIssuer) {
        this.candidateClient = candidateClient;
        this.authClient = authClient;
        this.tokenIssuer = tokenIssuer;
    }

    /**
     * Looks up candidate contact (name, email) from candidate-service using service token.
     */
    public java.util.Optional<Contact> findContact(UUID eventId, String tenantId, Integer candidateId) {
        try {
            Contact contact = candidateClient.get()
                    .uri(CONTACT_PATH, candidateId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenIssuer.issueCandidateContactToken(tenantId, eventId))
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(Contact.class);
            if (contact != null && candidateId.equals(contact.candidateId()) && !isBlank(contact.email())) {
                return java.util.Optional.of(contact);
            }
            return java.util.Optional.empty();
        } catch (Exception ex) {
            return java.util.Optional.empty();
        }
    }

    public ProvisioningAttemptResult provision(UUID eventId, String tenantId, Integer candidateId) {
        Contact contact;
        try {
            contact = candidateClient.get()
                    .uri(CONTACT_PATH, candidateId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenIssuer.issueCandidateContactToken(tenantId, eventId))
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(Contact.class);
        } catch (RuntimeException exception) {
            return classify("candidate-service contact lookup", exception);
        }
        if (contact == null || !candidateId.equals(contact.candidateId())) {
            return ProvisioningAttemptResult.permanent("candidate-service contact lookup: unexpected response");
        }
        if (isBlank(contact.email()) || isBlank(contact.name())) {
            return ProvisioningAttemptResult.permanent("candidate-service contact lookup: candidate has no usable name/email");
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", eventId.toString());
        body.put("candidateId", candidateId);
        body.put("email", contact.email());
        body.put("name", contact.name());
        try {
            Map<?, ?> response = authClient.post()
                    .uri(PROVISION_PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenIssuer.issueAuthProvisionToken(tenantId, eventId))
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(Map.class);
            Object outcome = response == null ? null : response.get("status");
            return ProvisioningAttemptResult.delivered(
                    outcome instanceof String text && ERROR_CODE.matcher(text).matches() ? text : "PROVISIONED");
        } catch (RuntimeException exception) {
            return classify("auth-service provisioning", exception);
        }
    }

    private ProvisioningAttemptResult classify(String step, RuntimeException exception) {
        if (exception instanceof RestClientResponseException response) {
            int status = response.getStatusCode().value();
            String code = errorCode(response);
            String error = step + ": HTTP " + status + (code == null ? "" : " " + code);
            if (code != null && RETRYABLE_ERROR_CODES.contains(code)) {
                return ProvisioningAttemptResult.retry(error);
            }
            if (PERMANENT_STATUSES.contains(status) || (status == 403 && "TENANT_MISMATCH".equals(code))) {
                return ProvisioningAttemptResult.permanent(error);
            }
            if (status == 401 || status == 403) {
                return ProvisioningAttemptResult.retry(error + " (service-token authentication/authorization failure)");
            }
            return ProvisioningAttemptResult.retry(error);
        }
        if (exception instanceof ResourceAccessException) {
            return ProvisioningAttemptResult.retry(step + ": unreachable or timed out (" + rootCauseType(exception) + ")");
        }
        if (exception instanceof RestClientException && rootCause(exception) instanceof IOException) {
            return ProvisioningAttemptResult.retry(step + ": unreachable or timed out (" + rootCauseType(exception) + ")");
        }
        return ProvisioningAttemptResult.retry(step + ": unreadable response (" + rootCauseType(exception) + ")");
    }

    /** The response's well-formed "error" code, or null — nothing else from the body. */
    private String errorCode(RestClientResponseException exception) {
        try {
            Object code = jsonMapper.readValue(exception.getResponseBodyAsString(), Map.class).get("error");
            return code instanceof String text && ERROR_CODE.matcher(text).matches() ? text : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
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
