package com.handigital.talenthiring.authservice.dto;

/**
 * One resolved display name for {@code GET /users/names}. Deliberately only the
 * id and a display name — no username, email, role or status — so any
 * authenticated caller can label user ids (requirements report, pickers)
 * without the {@code user.manage} access that {@code /users/staff} needs.
 */
public record UserNameResponse(Integer id, String name) {
}
