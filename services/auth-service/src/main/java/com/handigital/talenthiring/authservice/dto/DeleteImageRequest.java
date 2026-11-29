package com.handigital.talenthiring.authservice.dto;

import jakarta.validation.constraints.NotNull;

public record DeleteImageRequest(@NotNull Boolean imageDeleteStatus) {
}
