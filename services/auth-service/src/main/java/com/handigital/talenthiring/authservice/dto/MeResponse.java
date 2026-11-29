package com.handigital.talenthiring.authservice.dto;

import java.util.List;
import java.util.Set;

/** Current user plus their role, permissions and enabled modules — drives the
 * RBAC UI. Mirrors Python's {@code GET /users/me}. */
public record MeResponse(UserResponse user, String role, String roleLabel,
                          Set<String> permissions, List<String> modules) {
}
