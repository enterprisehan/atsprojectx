package com.handigital.talenthiring.authservice.permissions;

import java.util.List;
import java.util.Set;

/** Read model of a role as exposed by the RBAC registry/API — mirrors the dict
 * shape Python's {@code permissions/registry.py} keeps per role. */
public record RoleView(String name, String label, String description, List<String> modules,
                        boolean admin, boolean builtin, boolean active, Set<String> permissions) {
}
