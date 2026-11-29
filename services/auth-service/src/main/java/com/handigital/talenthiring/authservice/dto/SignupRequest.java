package com.handigital.talenthiring.authservice.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/** Admin-initiated invite-by-email account creation (Python's {@code /auth/signup}).
 * The acting admin comes from the verified JWT ({@code @PreAuthorize}), never
 * from the request body. */
public record SignupRequest(
        @NotBlank String username,
        @NotBlank String name,
        @NotBlank @Email String email,
        @NotBlank String userType) {
}
