package com.handigital.talenthiring.authservice.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * One-time bootstrap of the first management account (Python's
 * {@code /auth/signup-onetime}). Python gates this globally (one bootstrap for
 * the whole deployment); since this service adds multi-tenancy Python never
 * had, the gate is per-tenant instead — each tenant needs its own initial
 * admin, and this unauthenticated endpoint has no other way to learn which
 * tenant it's bootstrapping.
 */
public record SignupOneTimeRequest(
        @NotBlank String tenantId,
        @NotBlank String username,
        @NotBlank String password,
        @NotBlank String name,
        @NotBlank @Email String email) {
}
