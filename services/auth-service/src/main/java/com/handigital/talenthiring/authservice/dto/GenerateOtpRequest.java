package com.handigital.talenthiring.authservice.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record GenerateOtpRequest(@NotBlank String username, @NotBlank @Email String email) {
}
