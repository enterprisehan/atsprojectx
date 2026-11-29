package com.handigital.talenthiring.notificationservice.securelink;

import com.handigital.talenthiring.notificationservice.securelink.SecureLinkException.Code;

import java.util.regex.Pattern;

/**
 * The only form in which a secure link is ever received or stored: which
 * service resolves it, the link's name, and an opaque reference that service
 * understands. Never a URL, token, JTI or credential — the character set
 * alone rules out a scheme (':'), a path ('/'), a query ('?', '&', '='), a
 * fragment ('#'), whitespace, line breaks and a JWT (which needs '.').
 *
 * The reference is opaque and short, so it is safe as log metadata, but
 * toString() still prints only the resolver, the name and its length.
 */
public record SecureLinkReference(String resolver, String linkName, String linkRef) {

    static final Pattern RESOLVER = Pattern.compile("[a-z][a-z0-9-]{0,49}");
    static final Pattern LINK_NAME = Pattern.compile("[a-z][A-Za-z0-9]{0,63}");
    static final Pattern LINK_REF = Pattern.compile("[A-Za-z0-9_-]{1,100}");

    public SecureLinkReference {
        if (resolver == null || !RESOLVER.matcher(resolver).matches()) {
            throw invalid(linkName, "resolver name is malformed");
        }
        if (linkName == null || !LINK_NAME.matcher(linkName).matches()) {
            throw invalid(null, "link name is malformed");
        }
        if (linkRef == null || linkRef.isEmpty()) {
            throw invalid(linkName, "reference is missing");
        }
        if (linkRef.length() > 100) {
            throw invalid(linkName, "reference is longer than 100 characters");
        }
        if (!LINK_REF.matcher(linkRef).matches()) {
            throw invalid(linkName, "reference may contain only letters, digits, '-' and '_' "
                    + "(no URL, query, fragment, whitespace or token)");
        }
        // Base64 of a JSON object — the start of a JWT segment — is never an opaque reference.
        if (linkRef.startsWith("eyJ")) {
            throw invalid(linkName, "reference looks like an encoded token");
        }
    }

    private static SecureLinkException invalid(String linkName, String reason) {
        String name = linkName != null && LINK_NAME.matcher(linkName).matches() ? linkName : "?";
        return new SecureLinkException(Code.INVALID_REFERENCE, "secure link '" + name + "': " + reason);
    }

    @Override
    public String toString() {
        return "SecureLinkReference[resolver=" + resolver + ", linkName=" + linkName
                + ", linkRef=<" + (linkRef == null ? 0 : linkRef.length()) + " chars>]";
    }
}
