package com.handigital.talenthiring.notificationservice.securelink;

import java.util.Objects;

/**
 * One secure link a notification type requires: its name in secureLinks, the
 * only resolver allowed to resolve it, the template variable it fills, and
 * the shape its resolved URL must have.
 */
public record SecureLinkRule(String notificationType, String linkName, String resolver,
                             String templateVariable, ResolvedUrlPolicy urlPolicy) {

    public SecureLinkRule {
        Objects.requireNonNull(notificationType, "notificationType");
        Objects.requireNonNull(linkName, "linkName");
        Objects.requireNonNull(resolver, "resolver");
        Objects.requireNonNull(templateVariable, "templateVariable");
        Objects.requireNonNull(urlPolicy, "urlPolicy");
    }
}
