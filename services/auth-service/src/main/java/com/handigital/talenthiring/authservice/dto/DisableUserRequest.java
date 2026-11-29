package com.handigital.talenthiring.authservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** Toggles {@code is_verified} on the target account. The acting admin comes
 * from the authenticated principal, never from the body. */
public record DisableUserRequest(@NotBlank String userName, @NotNull Boolean userStatus) {
}
