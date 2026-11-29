package com.handigital.talenthiring.authservice.dto;

import jakarta.validation.constraints.NotBlank;

public record ActiveUsersRequest(@NotBlank String userName) {
}
