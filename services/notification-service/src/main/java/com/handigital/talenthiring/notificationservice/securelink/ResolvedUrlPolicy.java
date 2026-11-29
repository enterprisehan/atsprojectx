package com.handigital.talenthiring.notificationservice.securelink;

/**
 * The approved shape of one kind of resolved link. A URL that does not match
 * is refused with RESOLVED_URL_REJECTED and a fixed reason — never the URL.
 */
public interface ResolvedUrlPolicy {

    void check(String url);
}
