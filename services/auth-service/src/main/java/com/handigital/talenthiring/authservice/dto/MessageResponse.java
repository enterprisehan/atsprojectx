package com.handigital.talenthiring.authservice.dto;

/** Generic {@code {"message": "..."}} response for endpoints whose only
 * output is a human-readable confirmation — mirrors Python's {@code ApiResponse.ok(message=...)}. */
public record MessageResponse(String message) {
}
