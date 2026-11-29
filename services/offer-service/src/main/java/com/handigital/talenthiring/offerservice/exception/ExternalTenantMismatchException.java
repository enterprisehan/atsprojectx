package com.handigital.talenthiring.offerservice.exception;

/**
 * A downstream response belongs to a different tenant than the caller. The
 * downstream services already scope to the forwarded JWT's tenant, so this
 * only fires on a misbehaving response — the data is discarded, never used.
 */
public class ExternalTenantMismatchException extends ExternalServiceException {

    public ExternalTenantMismatchException(String serviceName, String resourceType, Object resourceId) {
        super(serviceName, serviceName + " returned " + resourceType + " " + resourceId
                + " for a different tenant than the caller", null);
    }
}
