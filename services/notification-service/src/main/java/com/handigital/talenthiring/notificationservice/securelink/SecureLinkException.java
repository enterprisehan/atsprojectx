package com.handigital.talenthiring.notificationservice.securelink;

/**
 * A secure link could not be accepted, resolved or used. The message names
 * the link, the resolver and a fixed reason — never a reference value, a
 * resolved URL, a token or a resolver's own error text — so it is safe to log
 * and to store.
 */
public class SecureLinkException extends RuntimeException {

    public enum Code {
        /** A stored/received reference is not a valid opaque reference. */
        INVALID_REFERENCE,
        /** The reference names a resolver that is not registered for any notification type. */
        UNSUPPORTED_RESOLVER,
        /** The resolver is registered, but not for this notification type and link. */
        RESOLVER_MISMATCH,
        /** The notification type requires a link that is absent, or carries one it does not define. */
        LINK_SET_MISMATCH,
        /** The rule exists but no resolver implementation is deployed. */
        RESOLVER_UNAVAILABLE,
        /** The resolver failed or returned nothing — possibly transient, so the delivery may be retried. */
        LINK_NOT_RESOLVED,
        /**
         * The owning service answered that this link can no longer be handed out
         * (expired, used, superseded, unknown). Final: retrying cannot change it.
         */
        LINK_NOT_AVAILABLE,
        /** The resolver returned a URL outside the approved shape for this link. */
        RESOLVED_URL_REJECTED
    }

    private final Code code;

    public SecureLinkException(Code code, String safeMessage) {
        super(code + ": " + safeMessage);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
