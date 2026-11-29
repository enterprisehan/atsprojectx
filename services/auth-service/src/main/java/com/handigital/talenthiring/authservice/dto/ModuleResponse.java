package com.handigital.talenthiring.authservice.dto;

import com.handigital.talenthiring.authservice.permissions.Module;

public record ModuleResponse(String key, String label, String description, boolean nav) {

    public static ModuleResponse from(Module m) {
        return new ModuleResponse(m.key(), m.label(), m.description(), m.nav());
    }
}
