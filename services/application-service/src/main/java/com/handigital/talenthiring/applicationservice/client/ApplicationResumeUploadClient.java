package com.handigital.talenthiring.applicationservice.client;

import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.security.ServiceTokenIssuer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Uploads one resume to document-service's internal boundary
 * (POST /internal/v1/applications/{id}/resume) for the resume upload relay —
 * its only caller. The service token is minted here from the APPLICATION
 * ENTITY the relay has just reloaded from the database, never from loose
 * ids; no caller's token is ever sent. The body carries only the filename and
 * the bytes. Every outcome becomes a ResumeUploadAttemptResult; nothing is
 * thrown, and nothing sensitive (token, body, filename, content) reaches a
 * result or a log.
 *
 * Classification:
 *   201, or 200 with replayed              -> DELIVERED (same document id on a retry)
 *   409 UPLOAD_IN_PROGRESS, 503, other 5xx -> RETRY
 *   401 / 403 / 404                        -> RETRY (key or flag rollout; bounded by max-attempts)
 *   timeout, connection failure            -> RETRY
 *   409 DOCUMENT_ALREADY_EXISTS            -> PERMANENT (a different resume is stored)
 *   413, 415, 422 (MALWARE_DETECTED), 400  -> PERMANENT
 */
@Component
public class ApplicationResumeUploadClient {

    static final String APPLICATION_RESUME_PATH = "/internal/v1/applications/{applicationId}/resume";
    private static final Pattern SAFE_CODE = Pattern.compile("^[A-Z][A-Z0-9_]{0,39}$");
    private static final int MAX_ERROR_BODY_BYTES = 8 * 1024;

    private final RestClient restClient;
    private final ServiceTokenIssuer tokenIssuer;
    private final JsonMapper json = new JsonMapper();

    public ApplicationResumeUploadClient(@Qualifier("resumeUploadDocumentServiceRestClient") RestClient restClient,
                                         ServiceTokenIssuer tokenIssuer) {
        this.restClient = restClient;
        this.tokenIssuer = tokenIssuer;
    }

    public ResumeUploadAttemptResult upload(Application application, String originalFilename, byte[] content) {
        String token = tokenIssuer.issueDocumentApplicationResumeToken(application);
        Map<String, String> body = Map.of(
                "originalFilename", originalFilename,
                "data", Base64.getEncoder().encodeToString(content));
        try {
            return restClient.post()
                    .uri(APPLICATION_RESUME_PATH, application.getId())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange((request, response) -> {
                        byte[] responseBody = response.getBody().readNBytes(MAX_ERROR_BODY_BYTES);
                        return classify(response.getStatusCode().value(), responseBody);
                    });
        } catch (Exception exception) {
            return ResumeUploadAttemptResult.retry("UNAVAILABLE_" + safeType(exception));
        }
    }

    ResumeUploadAttemptResult classify(int status, byte[] responseBody) {
        JsonNode node = parse(responseBody);
        String code = safeCode(node);
        if (status == 201 || status == 200) {
            UUID documentId = documentId(node);
            if (documentId == null) {
                return ResumeUploadAttemptResult.retry("HTTP_" + status + "_WITHOUT_DOCUMENT_ID");
            }
            return ResumeUploadAttemptResult.delivered(documentId);
        }
        if (status == 409) {
            return "UPLOAD_IN_PROGRESS".equals(code)
                    ? ResumeUploadAttemptResult.retry("UPLOAD_IN_PROGRESS")
                    : ResumeUploadAttemptResult.permanent(code == null ? "HTTP_409" : code);
        }
        if (status >= 500 || status == 401 || status == 403 || status == 404 || status == 408 || status == 429) {
            return ResumeUploadAttemptResult.retry(code != null ? code : "HTTP_" + status);
        }
        if (status == 413) {
            return ResumeUploadAttemptResult.permanent("TOO_LARGE");
        }
        if (status == 415) {
            return ResumeUploadAttemptResult.permanent("UNSUPPORTED_CONTENT");
        }
        return ResumeUploadAttemptResult.permanent(code != null ? code : "HTTP_" + status);
    }

    private JsonNode parse(byte[] responseBody) {
        if (responseBody == null || responseBody.length == 0) {
            return null;
        }
        try {
            return json.readTree(responseBody);
        } catch (Exception malformed) {
            return null;
        }
    }

    /** document-service's error code, only if it is a well-formed constant (never free text). */
    private static String safeCode(JsonNode node) {
        if (node == null || !node.has("code") || !node.get("code").isString()) {
            return null;
        }
        String code = node.get("code").asString();
        return SAFE_CODE.matcher(code).matches() ? code : null;
    }

    private static UUID documentId(JsonNode node) {
        if (node == null || !node.has("documentId") || !node.get("documentId").isString()) {
            return null;
        }
        try {
            return UUID.fromString(node.get("documentId").asString());
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static String safeType(Exception exception) {
        Throwable cause = exception;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause.getClass().getSimpleName().replaceAll("[^A-Za-z0-9]", "").toUpperCase();
    }
}
