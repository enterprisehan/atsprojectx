package com.handigital.talenthiring.offerservice.exception;

/**
 * The referenced application/candidate/job does not exist in the caller's
 * tenant (downstream 404).
 */
public class ExternalResourceNotFoundException extends ExternalServiceException {

    private final String resourceType;
    private final Object resourceId;

    public ExternalResourceNotFoundException(String serviceName, String resourceType, Object resourceId,
                                             Throwable cause) {
        super(serviceName, resourceType + " " + resourceId + " was not found by " + serviceName, cause);
        this.resourceType = resourceType;
        this.resourceId = resourceId;
    }

    public String getResourceType() {
        return resourceType;
    }

    public Object getResourceId() {
        return resourceId;
    }
}
