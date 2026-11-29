package com.handigital.talenthiring.authservice.security;

import java.util.Optional;

/**
 * One trusted caller on Auth's /internal/** boundary. Each implementation
 * verifies only its own service's key and grants only that service's scopes,
 * so one caller's token can never carry another caller's permission.
 */
public interface ServiceTokenVerifier {

    /** The verified principal, or empty for any token this verifier does not accept. Never throws. */
    Optional<ServicePrincipal> verify(String token);
}
