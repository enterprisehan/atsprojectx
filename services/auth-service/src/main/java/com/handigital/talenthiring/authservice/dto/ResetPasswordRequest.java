package com.handigital.talenthiring.authservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** {@code username} binds the OTP to one account — see AuthService.resetPassword:
 * without it the OTP could be checked across every account (ticket-mandated
 * fix, mirrors Python's own fix comment in schemas/auth.py). */
public record ResetPasswordRequest(
        @NotBlank String username,
        @NotBlank String otp,
        @NotBlank @Size(min = 6) String newPassword,
        @NotBlank String confirmPassword) {
}
