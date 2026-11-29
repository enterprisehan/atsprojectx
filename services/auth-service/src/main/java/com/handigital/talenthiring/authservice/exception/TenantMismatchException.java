package com.handigital.talenthiring.authservice.exception;

import org.springframework.http.HttpStatus;

/**
 * The caller sent an {@code X-Tenant-Id} header that does not match the tenant
 * embedded in their JWT. New in the Java implementation (ticket §14): Python has
 * no tenant concept at all. The JWT claim is always the trusted source of tenant
 * identity; a mismatched header is treated as a forged/stale assertion, not
 * silently overridden.
 */
public class TenantMismatchException extends AppException {

    public TenantMismatchException() {
        super(HttpStatus.FORBIDDEN, "TENANT_MISMATCH",
                "The X-Tenant-Id header does not match the authenticated tenant.");
    }

    public TenantMismatchException(String message) {
        super(HttpStatus.FORBIDDEN, "TENANT_MISMATCH", message);
    }
}
