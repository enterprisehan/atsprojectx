package com.handigital.talenthiring.authservice.permissions;

/**
 * One toggleable sidebar module (or permission-only group when {@code nav} is
 * false). Direct port of the dict entries in Python's {@code MODULES}
 * (app/permissions/modules.py).
 */
public record Module(String key, String label, String description, boolean nav) {

    public Module(String key, String label, String description) {
        this(key, label, description, true);
    }
}
