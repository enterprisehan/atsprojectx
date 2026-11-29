package com.handigital.talenthiring.authservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** Toggles {@code is_active} on the target account. */
public record DeactivateUserRequest(@NotBlank String userName, @NotNull Boolean userStatus) {
}
