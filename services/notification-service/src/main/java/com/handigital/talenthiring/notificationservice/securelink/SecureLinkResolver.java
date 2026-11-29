package com.handigital.talenthiring.notificationservice.securelink;

/**
 * Turns one opaque reference into the owning service's real, transient link —
 * just in time, for one delivery. The owning service signs the link; this
 * service never holds its signing keys, JTIs or token storage, and a resolver
 * implementation must not either.
 *
 * Implementations are registered as beans and selected by name; a reference
 * may only use a resolver its notification type's SecureLinkRule names.
 * None is deployed yet — the Offer Service implementation arrives with the
 * Offer integration (Step 10B). Callers never use a resolver directly: they go
 * through SecureLinkService, which validates the reference before and the
 * returned URL after.
 */
public interface SecureLinkResolver {

    /** The resolver name references use, e.g. {@code offer-service}. */
    String name();

    /**
     * @return the transient URL, or null when the reference cannot be resolved
     *         right now (an exception means the same; neither is ever echoed).
     *         Both may be transient. A resolver whose owning service says the
     *         link will never be available throws a SecureLinkException with
     *         code LINK_NOT_AVAILABLE instead, so it is not retried.
     */
    String resolve(String tenantId, String linkName, String linkRef);
}
