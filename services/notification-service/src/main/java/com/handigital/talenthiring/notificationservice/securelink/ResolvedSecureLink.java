package com.handigital.talenthiring.notificationservice.securelink;

/**
 * A secure link resolved just in time for one delivery: the transient URL,
 * which may carry the owning service's signed token, and the template
 * variable it fills.
 *
 * Only SecureLinkService can create one, and only after the URL has passed
 * the link's ResolvedUrlPolicy — that is why TemplateRenderer accepts this
 * type, and only this type, for a value its JWT check would otherwise refuse.
 * It must never be persisted, logged or put into notification variables;
 * toString() is redacted.
 */
public final class ResolvedSecureLink {

    private final String linkName;
    private final String templateVariable;
    private final String url;

    ResolvedSecureLink(String linkName, String templateVariable, String url) {
        this.linkName = linkName;
        this.templateVariable = templateVariable;
        this.url = url;
    }

    public String linkName() {
        return linkName;
    }

    /** The template placeholder this link may fill — and no other. */
    public String templateVariable() {
        return templateVariable;
    }

    /** The transient URL. Render it; never store or log it. */
    public String url() {
        return url;
    }

    @Override
    public String toString() {
        return "ResolvedSecureLink[" + linkName + " -> " + templateVariable + ", url redacted]";
    }
}
