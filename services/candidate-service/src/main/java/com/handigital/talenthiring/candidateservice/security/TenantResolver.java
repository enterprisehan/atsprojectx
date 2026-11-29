package com.handigital.talenthiring.candidateservice.security;

import org.springframework.security.access.AccessDeniedException;

public final class TenantResolver {

    private TenantResolver() {
    }

    /**
     * Resolves the effective tenant from the authenticated JWT principal.
     * The X-Tenant-ID header is treated only as an optional consistency check
     * and is NEVER trusted as the source of tenant identity.
     */
    public static String resolveTenant(
            String tenantHeader,
            AuthenticatedUser authenticatedUser
    ) {
        String authenticatedTenant = authenticatedUser.tenantId();

        if (tenantHeader != null
                && !tenantHeader.isBlank()
                && !tenantHeader.equals(authenticatedTenant)) {

            throw new AccessDeniedException(
                    "Tenant mismatch"
            );
        }

        return authenticatedTenant;
    }
}
