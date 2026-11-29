package com.handigital.talenthiring.jobservice.client;

import com.handigital.talenthiring.jobservice.exception.DownstreamDataUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestToUriTemplate;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Wire contract of the two report clients against the real response shapes:
 * application-service's ApiResponse envelope and auth-service's bare list.
 */
class ReportClientsTest {

    private static final String BEARER = "Bearer caller-token";

    @Test
    void applicationClient_forwardsTheCallerToken_andUnwrapsTheEnvelope() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://application-service");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ApplicationServiceClient client = new ApplicationServiceClientImpl(builder.build());
        UUID job = UUID.fromString("00000000-0000-4000-8000-00000000000a");

        server.expect(once(), requestTo("http://application-service/api/v1/applications/job-summary"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", BEARER))
                .andRespond(withSuccess("""
                        {"status":"success","message":null,"data":[
                          {"jobId":"%s","total":8,"inPipeline":2,"progressed":3,"rejected":3,"hired":2}
                        ]}""".formatted(job), MediaType.APPLICATION_JSON));

        assertThat(client.jobPipelineSummaries(BEARER)).containsExactly(new JobPipelineSummary(job, 8, 2, 3, 3, 2));
        server.verify();
    }

    @Test
    void applicationClient_errorStatus_isDownstreamUnavailable() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://application-service");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ApplicationServiceClient client = new ApplicationServiceClientImpl(builder.build());

        server.expect(requestTo("http://application-service/api/v1/applications/job-summary"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThrows(DownstreamDataUnavailableException.class, () -> client.jobPipelineSummaries(BEARER));
    }

    @Test
    void applicationClient_envelopeWithoutData_isDownstreamUnavailable() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://application-service");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ApplicationServiceClient client = new ApplicationServiceClientImpl(builder.build());

        server.expect(requestTo("http://application-service/api/v1/applications/job-summary"))
                .andRespond(withSuccess("{\"status\":\"success\",\"message\":null,\"data\":null}",
                        MediaType.APPLICATION_JSON));

        assertThrows(DownstreamDataUnavailableException.class, () -> client.jobPipelineSummaries(BEARER));
    }

    @Test
    void authClient_sendsOneCsvLookup_andReadsTheBareList() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://auth-service");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        AuthUserLookupClient client = new AuthUserLookupClientImpl(builder.build());

        server.expect(once(), requestToUriTemplate("http://auth-service/api/v1/users/names?ids={ids}", "5,21,22"))
                .andExpect(header("Authorization", BEARER))
                .andRespond(withSuccess("""
                        [{"id":5,"name":"Meera Iyer"},{"id":21,"name":"Asha Rao"}]""",
                        MediaType.APPLICATION_JSON));

        assertThat(client.findNames(List.of(5, 21, 22, 21), BEARER))
                .isEqualTo(Map.of(5, "Meera Iyer", 21, "Asha Rao"));
        server.verify();
    }

    @Test
    void authClient_splitsLargeLookupsAtTheAuthServiceCap() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://auth-service");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        AuthUserLookupClient client = new AuthUserLookupClientImpl(builder.build());
        List<Integer> ids = IntStream.rangeClosed(1, AuthUserLookupClientImpl.MAX_IDS_PER_REQUEST + 1).boxed().toList();

        server.expect(once(), requestTo(org.hamcrest.Matchers.startsWith("http://auth-service/api/v1/users/names")))
                .andRespond(withSuccess("[{\"id\":1,\"name\":\"One\"}]", MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(org.hamcrest.Matchers.startsWith("http://auth-service/api/v1/users/names")))
                .andExpect(queryParam("ids", String.valueOf(AuthUserLookupClientImpl.MAX_IDS_PER_REQUEST + 1)))
                .andRespond(withSuccess("[{\"id\":501,\"name\":\"Last\"}]", MediaType.APPLICATION_JSON));

        assertThat(client.findNames(ids, BEARER)).isEqualTo(Map.of(1, "One", 501, "Last"));
        server.verify();
    }

    @Test
    void authClient_serverError_isDownstreamUnavailable() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://auth-service");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        AuthUserLookupClient client = new AuthUserLookupClientImpl(builder.build());

        server.expect(requestTo(org.hamcrest.Matchers.startsWith("http://auth-service/api/v1/users/names")))
                .andRespond(withServerError());

        assertThrows(DownstreamDataUnavailableException.class, () -> client.findNames(List.of(5), BEARER));
    }
}
