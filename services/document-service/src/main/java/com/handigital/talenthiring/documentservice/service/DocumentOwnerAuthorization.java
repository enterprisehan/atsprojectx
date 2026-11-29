package com.handigital.talenthiring.documentservice.service;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Maps a document's {@code ownerType} to the Auth Service permission
 * required to view or edit it.
 *
 * {@code ownerType} identifies ownership/reference only — it is never itself
 * authorization. A caller with {@code candidate.view} may read a CANDIDATE
 * document; that says nothing about whether the same caller may read a JOB
 * or OFFER document, which are gated by their own, already-existing Auth
 * Service permissions. This intentionally reuses those permissions (see
 * auth-service's {@code Perm}/{@code Modules}) rather than inventing a
 * second, document-specific role model.
 *
 * Owner types with no entry here are denied by default rather than guessed
 * at — e.g. an eventual EMPLOYEE/HRMS document type has no corresponding
 * Auth Service permission yet, so it stays unmapped (and therefore
 * inaccessible) until that permission actually exists.
 */
final class DocumentOwnerAuthorization {

    private DocumentOwnerAuthorization() {
    }

    private static final Map<String, String> VIEW_PERMISSIONS = Map.of(
            "CANDIDATE", "candidate.view",
            "APPLICATION", "candidate.view",
            "JOB", "job.manage",
            "OFFER", "offer.view"
    );

    private static final Map<String, String> EDIT_PERMISSIONS = Map.of(
            "CANDIDATE", "candidate.edit",
            "APPLICATION", "candidate.edit",
            "JOB", "job.manage",
            "OFFER", "offer.manage"
    );

    static boolean canView(String ownerType, Set<String> callerPermissions) {
        return has(VIEW_PERMISSIONS, ownerType, callerPermissions);
    }

    static boolean canEdit(String ownerType, Set<String> callerPermissions) {
        return has(EDIT_PERMISSIONS, ownerType, callerPermissions);
    }

    private static boolean has(Map<String, String> table, String ownerType, Set<String> callerPermissions) {
        if (ownerType == null || callerPermissions == null) {
            return false;
        }
        String required = table.get(ownerType.toUpperCase(Locale.ROOT));
        return required != null && callerPermissions.contains(required);
    }
}
