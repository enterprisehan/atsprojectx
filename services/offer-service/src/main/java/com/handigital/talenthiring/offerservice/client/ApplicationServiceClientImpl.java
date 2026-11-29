package com.handigital.talenthiring.offerservice.client;

import com.handigital.talenthiring.offerservice.security.CurrentRequestTokenResolver;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.UUID;

@Component
public class ApplicationServiceClientImpl implements ApplicationServiceClient {

    private static final String SERVICE = "application-service";
    private static final String RESOURCE = "Application";

    private final ExternalServiceCalls calls;

    public ApplicationServiceClientImpl(@Qualifier("applicationServiceRestClient") RestClient restClient,
                                        CurrentRequestTokenResolver tokenResolver) {
        this.calls = new ExternalServiceCalls(SERVICE, restClient, tokenResolver);
    }

    // application-service wraps responses in { status, message, data }.
    private record ApplicationEnvelope(ApplicationSummary data) {
    }

    @Override
    public ApplicationSummary getApplication(UUID applicationId, String callerTenantId) {
        ExternalServiceCalls.requireCallerTenant(callerTenantId);

        ApplicationSummary application = calls.get(RESOURCE, applicationId,
                "/api/v1/applications/{applicationId}", ApplicationEnvelope.class, ApplicationEnvelope::data);

        calls.requirePresent(RESOURCE, applicationId, application.applicationId(), application.tenantId(),
                application.candidateId(), application.jobId());
        calls.requireSameId(RESOURCE, applicationId, application.applicationId());
        calls.requireTenant(RESOURCE, applicationId, application.tenantId(), callerTenantId);
        return application;
    }
}
