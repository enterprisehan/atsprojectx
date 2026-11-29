package com.handigital.talenthiring.discoveryserver;

import com.netflix.appinfo.DataCenterInfo;
import com.netflix.appinfo.InstanceInfo;
import com.netflix.appinfo.InstanceInfo.InstanceStatus;
import com.netflix.appinfo.MyDataCenterInfo;
import com.netflix.discovery.shared.resolver.DefaultEndpoint;
import com.netflix.discovery.shared.transport.EurekaHttpClient;
import com.netflix.eureka.registry.PeerAwareInstanceRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cloud.configuration.TlsProperties;
import org.springframework.cloud.netflix.eureka.TimeoutProperties;
import org.springframework.cloud.netflix.eureka.http.DefaultEurekaClientHttpRequestFactorySupplier;
import org.springframework.cloud.netflix.eureka.http.RestClientTransportClientFactory;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.handigital.talenthiring.discoveryserver.TestCredentials.CLIENT_PASSWORD;
import static com.handigital.talenthiring.discoveryserver.TestCredentials.CLIENT_USERNAME;
import static com.handigital.talenthiring.discoveryserver.TestCredentials.DASHBOARD_PASSWORD;
import static com.handigital.talenthiring.discoveryserver.TestCredentials.DASHBOARD_USERNAME;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The registry API boundary, driven by the same HTTP client a Spring Cloud
 * Eureka client uses (RestClientTransportClientFactory, credentials in the
 * defaultZone URL), so the requests match real registrations exactly.
 */
@ExtendWith(OutputCaptureExtension.class)
class RegistrySecurityIntegrationTest extends SecuredServerIntegrationTest {

    @Autowired
    PeerAwareInstanceRegistry registry;

    private final List<RestClientTransportClientFactory> factories = new ArrayList<>();
    private final List<EurekaHttpClient> clients = new ArrayList<>();

    @AfterEach
    void shutDownClients() {
        clients.forEach(EurekaHttpClient::shutdown);
        factories.forEach(RestClientTransportClientFactory::shutdown);
    }

    @Test
    void authenticatedClientCanRegisterRenewChangeStatusAndCancel() {
        EurekaHttpClient client = eurekaClient(CLIENT_USERNAME, CLIENT_PASSWORD);
        InstanceInfo instance = newInstance();

        assertThat(client.register(instance).getStatusCode()).isEqualTo(204);
        assertThat(registered(instance)).isNotNull();

        assertThat(client.getInstance(instance.getAppName(), instance.getId()).getStatusCode()).isEqualTo(200);
        assertThat(client.getApplications().getStatusCode()).isEqualTo(200);
        assertThat(client.getDelta().getStatusCode()).isEqualTo(200);

        assertThat(client.sendHeartBeat(instance.getAppName(), instance.getId(), instance, null).getStatusCode())
                .isEqualTo(200);

        assertThat(client.statusUpdate(instance.getAppName(), instance.getId(), InstanceStatus.OUT_OF_SERVICE, instance)
                .getStatusCode()).isEqualTo(200);
        assertThat(registered(instance).getStatus()).isEqualTo(InstanceStatus.OUT_OF_SERVICE);

        assertThat(client.deleteStatusOverride(instance.getAppName(), instance.getId(), instance).getStatusCode())
                .isEqualTo(200);

        assertThat(client.cancel(instance.getAppName(), instance.getId()).getStatusCode()).isEqualTo(200);
        assertThat(registered(instance)).isNull();
    }

    @Test
    void unauthenticatedRegistrationIsRejected() {
        InstanceInfo instance = newInstance();

        assertThat(eurekaClient(null, null).register(instance).getStatusCode()).isEqualTo(401);
        assertThat(registered(instance)).isNull();
    }

    @Test
    void wrongPasswordIsRejected() {
        InstanceInfo instance = newInstance();

        assertThat(eurekaClient(CLIENT_USERNAME, "wrong-" + CLIENT_PASSWORD).register(instance).getStatusCode())
                .isEqualTo(401);
        assertThat(registered(instance)).isNull();
    }

    @Test
    void dashboardAccountCannotRegister() {
        InstanceInfo instance = newInstance();

        assertThat(eurekaClient(DASHBOARD_USERNAME, DASHBOARD_PASSWORD).register(instance).getStatusCode())
                .isEqualTo(403);
        assertThat(registered(instance)).isNull();
    }

    @Test
    void unauthenticatedCallersCannotDeregisterOrChangeStatus() throws Exception {
        EurekaHttpClient authorized = eurekaClient(CLIENT_USERNAME, CLIENT_PASSWORD);
        EurekaHttpClient anonymous = eurekaClient(null, null);
        InstanceInfo instance = newInstance();
        assertThat(authorized.register(instance).getStatusCode()).isEqualTo(204);

        assertThat(anonymous.statusUpdate(instance.getAppName(), instance.getId(), InstanceStatus.OUT_OF_SERVICE, instance)
                .getStatusCode()).isEqualTo(401);
        // Raw request: on a 401 the Eureka client fails parsing the error body as an InstanceInfo.
        assertThat(send("PUT", "/eureka/apps/" + instance.getAppName() + "/" + instance.getId() + "?status=UP",
                Map.of(), null).statusCode()).isEqualTo(401);
        assertThat(anonymous.cancel(instance.getAppName(), instance.getId()).getStatusCode()).isEqualTo(401);
        assertThat(registered(instance)).isNotNull();
        assertThat(registered(instance).getStatus()).isEqualTo(InstanceStatus.UP);

        assertThat(authorized.cancel(instance.getAppName(), instance.getId()).getStatusCode()).isEqualTo(200);
    }

    @Test
    void unauthenticatedRegistryReadIsRejectedWithoutBrowserChallenge() throws Exception {
        for (String path : List.of("/eureka/apps", "/eureka/apps/", "/eureka/apps/delta", "/eureka/vips/x")) {
            HttpResponse<String> response = get(path, Map.of("Accept", "application/json"));

            assertThat(response.statusCode()).as(path).isEqualTo(401);
            assertThat(response.body()).isEqualTo("{\"status\":401,\"error\":\"AUTH_ERROR\"}");
            // No challenge, so a browser never prompts for (and then caches) Basic credentials.
            assertThat(response.headers().firstValue("WWW-Authenticate")).as(path).isEmpty();
        }
    }

    @Test
    void dashboardSessionDoesNotAuthenticateRegistryApi() throws Exception {
        // CSRF is off on /eureka/**; this is why that is safe: a browser's session cookie counts for nothing there.
        String session = loginCookie(DASHBOARD_USERNAME, DASHBOARD_PASSWORD);
        String appName = "CSRF-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();

        HttpResponse<String> response = send("POST", "/eureka/apps/" + appName,
                Map.of("Cookie", session, "Content-Type", "application/json"),
                "{\"instance\":{\"instanceId\":\"x\",\"hostName\":\"x\",\"app\":\"" + appName + "\"}}");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(registry.getApplication(appName)).isNull();
    }

    @Test
    void serverOnlyEndpointsAreDeniedEvenToClients() throws Exception {
        String auth = basic(CLIENT_USERNAME, CLIENT_PASSWORD);

        assertThat(send("POST", "/eureka/peerreplication/batch",
                Map.of("Authorization", auth, "Content-Type", "application/json"), "{\"replicationList\":[]}")
                .statusCode()).isEqualTo(403);
        assertThat(send("PUT", "/eureka/asg/x/status?value=ENABLED", Map.of("Authorization", auth), null)
                .statusCode()).isEqualTo(403);
        assertThat(get("/eureka/serverinfo/statusoverrides", Map.of("Authorization", auth)).statusCode())
                .isEqualTo(403);
    }

    @Test
    void credentialsNeverAppearInResponsesOrLogs(CapturedOutput output) throws Exception {
        EurekaHttpClient client = eurekaClient(CLIENT_USERNAME, CLIENT_PASSWORD);
        InstanceInfo instance = newInstance();
        assertThat(client.register(instance).getStatusCode()).isEqualTo(204);
        assertThat(eurekaClient(CLIENT_USERNAME, CLIENT_PASSWORD + "x").register(newInstance()).getStatusCode())
                .isEqualTo(401);
        assertThat(eurekaClient(DASHBOARD_USERNAME, DASHBOARD_PASSWORD).register(newInstance()).getStatusCode())
                .isEqualTo(403);
        List<HttpResponse<String>> responses = List.of(
                get("/eureka/apps/" + instance.getAppName(),
                        Map.of("Authorization", basic(CLIENT_USERNAME, CLIENT_PASSWORD), "Accept", "application/json")),
                get("/eureka/apps", Map.of("Authorization", basic(CLIENT_USERNAME, CLIENT_PASSWORD + "x"))),
                get("/eureka/apps", Map.of("Authorization", basic(DASHBOARD_USERNAME, DASHBOARD_PASSWORD))));
        assertThat(client.cancel(instance.getAppName(), instance.getId()).getStatusCode()).isEqualTo(200);

        assertNoCredentials(responses);
        assertNoCredentials(output.getAll());
    }

    private EurekaHttpClient eurekaClient(String username, String password) {
        String userInfo = username == null ? "" : username + ":" + password + "@";
        RestClientTransportClientFactory factory = new RestClientTransportClientFactory(new TlsProperties(),
                new DefaultEurekaClientHttpRequestFactorySupplier(new TimeoutProperties(), Set.of()));
        EurekaHttpClient client = factory.newClient(
                new DefaultEndpoint("http://" + userInfo + "127.0.0.1:" + port + "/eureka/"));
        factories.add(factory);
        clients.add(client);
        return client;
    }

    private InstanceInfo registered(InstanceInfo instance) {
        return registry.getInstanceByAppAndId(instance.getAppName(), instance.getId());
    }

    private static InstanceInfo newInstance() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        return InstanceInfo.Builder.newBuilder()
                .setAppName("SECURITY-TEST-" + suffix.toUpperCase())
                .setInstanceId("security-test-" + suffix)
                .setHostName("127.0.0.1")
                .setIPAddr("127.0.0.1")
                .setPort(9)
                .setVIPAddress("security-test")
                .setDataCenterInfo(new MyDataCenterInfo(DataCenterInfo.Name.MyOwn))
                .setStatus(InstanceStatus.UP)
                .build();
    }
}
