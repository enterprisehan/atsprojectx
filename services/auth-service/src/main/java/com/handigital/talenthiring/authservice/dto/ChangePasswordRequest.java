package com.handigital.talenthiring.authservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Self-service password change — the account acted on is always the
 * authenticated caller, never a body-supplied id (ticket §4). */
public record ChangePasswordRequest(
        @NotBlank String oldPassword,
        @NotBlank @Size(min = 6) String newPassword,
        @NotBlank String confirmPassword) {
}
