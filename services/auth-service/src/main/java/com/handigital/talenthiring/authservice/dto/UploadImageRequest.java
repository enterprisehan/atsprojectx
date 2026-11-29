package com.handigital.talenthiring.authservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record UploadImageRequest(@NotBlank String image, @NotBlank String filename,
                                  @NotNull Boolean imageDeleteStatus) {
}
