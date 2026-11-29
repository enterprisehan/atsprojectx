package com.handigital.talenthiring.interviewservice.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Identity lookups against auth-service, always with the caller's own token, so
 * every result is scoped to the caller's tenant by auth-service itself. Nothing
 * is kept between calls: an email is not unique across tenants, and a remembered
 * answer would outlive the account it describes or a failed lookup.
 */
@Component
public class AuthServiceClient {

    private static final Logger log = LoggerFactory.getLogger(AuthServiceClient.class);
    private final RestClient restClient;

    public AuthServiceClient(@Qualifier("authServiceRestClient") RestClient restClient) {
        this.restClient = restClient;
    }

    /**
     * The active staff accounts of the caller's tenant, by normalized email, for
     * one request. Unavailable (never partial) when auth-service cannot answer.
     * Read from auth-service's UserOptionsResponse: {options: [...], matchedDepartment}.
     */
    public record AttendeeDirectory(boolean available, Map<String, Integer> userIds, Set<String> ambiguous) {

        public AttendeeDirectory {
            userIds = Map.copyOf(userIds);
            ambiguous = Set.copyOf(ambiguous);
        }

        public static AttendeeDirectory unavailable() {
            return new AttendeeDirectory(false, Map.of(), Set.of());
        }

        /** More than one active account in the caller's tenant has this email. */
        public boolean isAmbiguous(String email) {
            return email != null && ambiguous.contains(normalize(email));
        }

        /** Null when the email has no account in the caller's tenant, or more than one. */
        public Integer userIdFor(String email) {
            return email == null ? null : userIds.get(normalize(email));
        }
    }

    public String resolveEmail(Integer userId, String bearerToken) {
        if (userId == null || bearerToken == null || bearerToken.isBlank()) {
            return null;
        }

        try {
            Map<?, ?> me = restClient.get()
                    .uri("/api/v1/users/me")
                    .header("Authorization", bearerHeader(bearerToken))
                    .retrieve()
                    .body(Map.class);
            if (me != null && me.get("user") instanceof Map<?, ?> userMap) {
                Object emailObj = userMap.get("email");
                if (emailObj instanceof String email && !email.isBlank()) {
                    return normalize(email);
                }
            }
        } catch (Exception ex) {
            log.debug("Could not resolve email from auth-service for userId {}: {}", userId, ex.getMessage());
        }
        return null;
    }

    public AttendeeDirectory resolveAttendeeUserIds(String bearerToken) {
        if (bearerToken == null || bearerToken.isBlank()) {
            return AttendeeDirectory.unavailable();
        }
        try {
            Map<?, ?> res = restClient.get()
                    .uri("/api/v1/users/attendee-options")
                    .header("Authorization", bearerHeader(bearerToken))
                    .retrieve()
                    .body(Map.class);
            if (res == null || !(res.get("options") instanceof List<?> options)) {
                log.warn("auth-service returned no attendee options; attendee IDs are not resolved for this request.");
                return AttendeeDirectory.unavailable();
            }
            return directoryOf(options);
        } catch (Exception ex) {
            log.warn("Could not load attendee options from auth-service ({}); attendee IDs are not resolved "
                    + "for this request.", ex.getClass().getSimpleName());
            return AttendeeDirectory.unavailable();
        }
    }

    private static AttendeeDirectory directoryOf(List<?> options) {
        Map<String, Integer> userIds = new HashMap<>();
        Set<String> ambiguous = new HashSet<>();
        for (Object item : options) {
            if (item instanceof Map<?, ?> user
                    && Boolean.TRUE.equals(user.get("active"))
                    && user.get("id") instanceof Number id
                    && user.get("email") instanceof String email
                    && !email.isBlank()) {
                String normalized = normalize(email);
                Integer previous = userIds.putIfAbsent(normalized, id.intValue());
                if (previous != null && previous != id.intValue()) {
                    ambiguous.add(normalized);
                }
            }
        }
        ambiguous.forEach(userIds::remove);
        return new AttendeeDirectory(true, userIds, ambiguous);
    }

    private static String bearerHeader(String bearerToken) {
        return bearerToken.startsWith("Bearer ") ? bearerToken : "Bearer " + bearerToken;
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
