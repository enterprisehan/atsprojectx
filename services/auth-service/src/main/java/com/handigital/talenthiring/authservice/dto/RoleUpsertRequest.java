package com.handigital.talenthiring.authservice.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

/** {@code name} is required on create, ignored on update (the path variable
 * wins) — mirrors Python's {@code RoleUpsert} schema. */
public record RoleUpsertRequest(String name, @NotBlank String label, String description,
                                 List<String> modules, boolean admin) {
}
