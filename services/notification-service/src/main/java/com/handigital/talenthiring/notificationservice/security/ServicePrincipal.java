package com.handigital.talenthiring.notificationservice.security;

import java.util.Set;
import java.util.UUID;

/**
 * A calling service, authenticated by a service token on /internal/**.
 *
 * Every field comes from the verified, signed token: serviceName is the
 * verified issuer, tenantId is the only tenant this caller may act for, and
 * eventId binds the token to one producer event. There is deliberately no
 * user ID, permission set or business ID — Notification Service stays generic,
 * and a service principal can never reach a staff code path.
 */
public record ServicePrincipal(
        String serviceName,
        Set<String> scopes,
        String tenantId,
        UUID eventId
) {

    public ServicePrincipal {
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
    }
}
