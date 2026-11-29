package com.handigital.talenthiring.offerservice.client;

import com.handigital.talenthiring.offerservice.security.CurrentRequestTokenResolver;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.UUID;
import java.util.function.Function;

@Component
public class JobServiceClientImpl implements JobServiceClient {

    private static final String SERVICE = "job-service";
    private static final String RESOURCE = "Job";

    private final ExternalServiceCalls calls;

    public JobServiceClientImpl(@Qualifier("jobServiceRestClient") RestClient restClient,
                                CurrentRequestTokenResolver tokenResolver) {
        this.calls = new ExternalServiceCalls(SERVICE, restClient, tokenResolver);
    }

    @Override
    public JobSummary getJob(UUID jobId, String callerTenantId) {
        ExternalServiceCalls.requireCallerTenant(callerTenantId);

        // Unlike application- and candidate-service, job-service's GET /{jobId}
        // returns the JobResponse itself — no { status, message, data } envelope.
        JobSummary job = calls.get(RESOURCE, jobId, "/api/v1/jobs/{jobId}", JobSummary.class, Function.identity());

        calls.requirePresent(RESOURCE, jobId, job.jobId(), job.tenantId(), job.title());
        calls.requireSameId(RESOURCE, jobId, job.jobId());
        calls.requireTenant(RESOURCE, jobId, job.tenantId(), callerTenantId);
        return job;
    }
}
