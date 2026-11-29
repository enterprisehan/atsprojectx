package com.handigital.talenthiring.authservice.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Admin sets the password directly and the account is immediately
 * active+verified — distinct from {@link SignupRequest}'s email-invite flow
 * (Python's {@code create_staff} vs {@code signup}; both preserved). */
public record CreateStaffRequest(
        @NotBlank String username,
        @NotBlank String name,
        @NotBlank @Email String email,
        @NotBlank String userType,
        @NotBlank @Size(min = 6) String password,
        String department) {
}
