package com.handigital.talenthiring.authservice.dto;

import com.handigital.talenthiring.authservice.permissions.RoleView;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

public record RoleResponse(String name, String label, String description, List<String> modules,
                            boolean admin, boolean builtin, boolean active, Set<String> permissions) {

    public static RoleResponse from(RoleView v) {
        return new RoleResponse(v.name(), v.label(), v.description(), v.modules(), v.admin(),
                v.builtin(), v.active(), new TreeSet<>(v.permissions()));
    }
}
