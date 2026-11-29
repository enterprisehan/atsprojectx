package com.handigital.talenthiring.notificationservice.template;

import java.util.Set;

/**
 * One version of one notification template, in one locale, owned by the
 * platform (tenantId null) or by one tenant (an override).
 *
 * Identity: (tenantId, key, version, locale). Versions are numbered per owner
 * and key. active=false keeps a version on record but never resolves it;
 * defaultVersion marks the version used when the caller asks for none — at
 * most one per (owner, key, locale), and only an active one.
 *
 * variables is the template's contract: exactly the names its placeholders
 * use. subject and textBody are required; htmlBody is optional. Template
 * text never reaches toString(), logs or error messages.
 */
public record TemplateDefinition(
        String tenantId,
        String key,
        int version,
        String locale,
        boolean active,
        boolean defaultVersion,
        Set<String> variables,
        String subject,
        String textBody,
        String htmlBody
) {

    public TemplateDefinition {
        variables = variables == null ? Set.of() : Set.copyOf(variables);
    }

    public boolean isPlatform() {
        return tenantId == null;
    }

    /** Identifiers only — safe for logs and errors. */
    public String describe() {
        return (tenantId == null ? "platform" : "tenant") + " template " + key + " v" + version + " (" + locale + ")";
    }

    @Override
    public String toString() {
        return "TemplateDefinition[" + describe() + ", active=" + active + ", default=" + defaultVersion
                + ", variables=" + variables.size() + ", content redacted]";
    }
}
