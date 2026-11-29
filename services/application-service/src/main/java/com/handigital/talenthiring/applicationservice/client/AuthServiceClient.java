package com.handigital.talenthiring.applicationservice.client;


import java.util.Optional;

/**
 * Service-to-service client against auth-service. REST only — never auth-service's
 * database.
 */
public interface AuthServiceClient {

    /**
     * The caller's current display name from {@code GET /users/me}, read from
     * auth-service's user row on every call (the JWT does not carry it).
     *
     * @param authorization the caller's own {@code Authorization} header value
     * @return empty when auth-service returns no name
     */
    Optional<String> currentUserName(String authorization);
}
