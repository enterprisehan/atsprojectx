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
import static com.handigital.talenthiring.discoveryserver.TestCredentials.READER_PASSWORD;
import static com.handigital.talenthiring.discoveryserver.TestCredentials.READER_USERNAME;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The read-only registry-reader account (the API Gateway's): it may read the
 * registry through {@code GET /eureka/apps/**}, the calls a fetching Eureka
 * client makes, and nothing else. Every write is answered 403 and leaves the
 * registry unchanged; the client account keeps all of its operations.
 */
@ExtendWith(OutputCaptureExtension.class)
class RegistryReaderSecurityIntegrationTest extends SecuredServerIntegrationTest {

    @Autowired
    PeerAwareInstanceRegistry registry;

    private final List<RestClientTransportClientFactory> factories = new ArrayList<>();
    private final List<EurekaHttpClient> clients = new ArrayList<>();
    private final List<InstanceInfo> registered = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        EurekaHttpClient client = eurekaClient(CLIENT_USERNAME, CLIENT_PASSWORD);
        registered.forEach(instance -> client.cancel(instance.getAppName(), instance.getId()));
        clients.forEach(EurekaHttpClient::shutdown);
        factories.forEach(RestClientTransportClientFactory::shutdown);
    }

    @Test
    void readerCanReadTheRegistry() {
        InstanceInfo instance = registerWithClientAccount();
        EurekaHttpClient reader = eurekaClient(READER_USERNAME, READER_PASSWORD);

        var applications = reader.getApplications();
        assertThat(applications.getStatusCode()).isEqualTo(200);
        assertThat(applications.getEntity().getRegisteredApplications(instance.getAppName())).isNotNull();
        assertThat(applications.getEntity().getRegisteredApplications(instance.getAppName()).getInstances())
                .extracting(InstanceInfo::getId)
                .contains(instance.getId());
        assertThat(reader.getDelta().getStatusCode()).isEqualTo(200);
        assertThat(reader.getApplication(instance.getAppName()).getStatusCode()).isEqualTo(200);
        assertThat(reader.getApplication(instance.getAppName()).getEntity().getName())
                .isEqualTo(instance.getAppName());
        var single = reader.getInstance(instance.getAppName(), instance.getId());
        assertThat(single.getStatusCode()).isEqualTo(200);
        assertThat(single.getEntity().getHostName()).isEqualTo("127.0.0.1");
    }

    @Test
    void readerCannotRegister() {
        InstanceInfo instance = newInstance();

        assertThat(eurekaClient(READER_USERNAME, READER_PASSWORD).register(instance).getStatusCode()).isEqualTo(403);
        assertThat(registered(instance)).isNull();
    }

    @Test
    void readerCannotOverwriteAnExistingRegistration() {
        InstanceInfo original = registerWithClientAccount();
        InstanceInfo hijack = new InstanceInfo.Builder(original).setHostName("attacker.example").setIPAddr("10.0.0.66")
                .build();

        assertThat(eurekaClient(READER_USERNAME, READER_PASSWORD).register(hijack).getStatusCode()).isEqualTo(403);
        assertThat(registered(original).getHostName()).isEqualTo("127.0.0.1");
    }

    @Test
    void readerCannotRenewChangeStatusRemoveOverridesEditMetadataOrDeregister() throws Exception {
        InstanceInfo instance = registerWithClientAccount();
        String path = "/eureka/apps/" + instance.getAppName() + "/" + instance.getId();
        Map<String, String> reader = Map.of("Authorization", basic(READER_USERNAME, READER_PASSWORD));

        assertThat(send("PUT", path + "?status=UP", reader, null).statusCode()).as("heartbeat").isEqualTo(403);
        assertThat(send("PUT", path + "/status?value=OUT_OF_SERVICE", reader, null).statusCode())
                .as("status override").isEqualTo(403);
        assertThat(send("DELETE", path + "/status", reader, null).statusCode()).as("override removal").isEqualTo(403);
        assertThat(send("PUT", path + "/metadata?owner=reader", reader, null).statusCode()).as("metadata")
                .isEqualTo(403);
        assertThat(send("DELETE", path, reader, null).statusCode()).as("deregister").isEqualTo(403);

        InstanceInfo after = registered(instance);
        assertThat(after).isNotNull();
        assertThat(after.getStatus()).isEqualTo(InstanceStatus.UP);
        assertThat(after.getOverriddenStatus()).isEqualTo(InstanceStatus.UNKNOWN);
        assertThat(after.getMetadata()).doesNotContainKey("owner");
    }

    @Test
    void readerGetsNoOtherMethodOnTheApplicationsTree() throws Exception {
        Map<String, String> reader = Map.of("Authorization", basic(READER_USERNAME, READER_PASSWORD));

        for (String method : List.of("HEAD", "OPTIONS", "PATCH")) {
            assertThat(send(method, "/eureka/apps/", reader, null).statusCode()).as(method).isEqualTo(403);
        }
    }

    @Test
    void readerCannotUseAnyOtherRegistryEndpoint() throws Exception {
        String auth = basic(READER_USERNAME, READER_PASSWORD);

        for (String path : List.of("/eureka/vips/security-test", "/eureka/svips/security-test",
                "/eureka/instances/security-test", "/eureka/serverinfo/statusoverrides")) {
            assertThat(get(path, Map.of("Authorization", auth, "Accept", "application/json")).statusCode())
                    .as(path).isEqualTo(403);
        }
        assertThat(send("POST", "/eureka/peerreplication/batch",
                Map.of("Authorization", auth, "Content-Type", "application/json"), "{\"replicationList\":[]}")
                .statusCode()).isEqualTo(403);
    }

    @Test
    void readerCannotUseTheDashboard() throws Exception {
        String session = loginCookie(READER_USERNAME, READER_PASSWORD);

        assertThat(get("/", Map.of("Cookie", session, "Accept", "text/html")).statusCode()).isEqualTo(403);
    }

    @Test
    void wrongReaderPasswordIsRejected() throws Exception {
        HttpResponse<String> response = get("/eureka/apps/", Map.of(
                "Authorization", basic(READER_USERNAME, READER_PASSWORD + "x"), "Accept", "application/json"));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate")).isEmpty();
    }

    @Test
    void theClientAccountStillRegistersAndReads() {
        InstanceInfo instance = registerWithClientAccount();
        EurekaHttpClient client = eurekaClient(CLIENT_USERNAME, CLIENT_PASSWORD);

        assertThat(client.getApplications().getStatusCode()).isEqualTo(200);
        assertThat(client.sendHeartBeat(instance.getAppName(), instance.getId(), instance, null).getStatusCode())
                .isEqualTo(200);
    }

    @Test
    void readerCredentialsNeverAppearInResponsesOrLogs(CapturedOutput output) throws Exception {
        InstanceInfo instance = registerWithClientAccount();
        EurekaHttpClient reader = eurekaClient(READER_USERNAME, READER_PASSWORD);
        assertThat(reader.getApplications().getStatusCode()).isEqualTo(200);
        assertThat(reader.register(newInstance()).getStatusCode()).isEqualTo(403);
        assertThat(reader.cancel(instance.getAppName(), instance.getId()).getStatusCode()).isEqualTo(403);
        List<HttpResponse<String>> responses = List.of(
                get("/eureka/apps/", Map.of("Authorization", basic(READER_USERNAME, READER_PASSWORD),
                        "Accept", "application/json")),
                get("/eureka/apps/", Map.of("Authorization", basic(READER_USERNAME, READER_PASSWORD + "x"))),
                send("DELETE", "/eureka/apps/" + instance.getAppName() + "/" + instance.getId(),
                        Map.of("Authorization", basic(READER_USERNAME, READER_PASSWORD)), null));

        assertNoCredentials(responses);
        assertNoCredentials(output.getAll());
    }

    private InstanceInfo registerWithClientAccount() {
        InstanceInfo instance = newInstance();
        assertThat(eurekaClient(CLIENT_USERNAME, CLIENT_PASSWORD).register(instance).getStatusCode()).isEqualTo(204);
        registered.add(instance);
        return instance;
    }

    /** The transport a Spring Cloud Eureka client uses; user info here is a test-only shortcut. */
    private EurekaHttpClient eurekaClient(String username, String password) {
        RestClientTransportClientFactory factory = new RestClientTransportClientFactory(new TlsProperties(),
                new DefaultEurekaClientHttpRequestFactorySupplier(new TimeoutProperties(), Set.of()));
        EurekaHttpClient client = factory.newClient(
                new DefaultEndpoint("http://" + username + ":" + password + "@127.0.0.1:" + port + "/eureka/"));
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
                .setAppName("READER-TEST-" + suffix.toUpperCase())
                .setInstanceId("reader-test-" + suffix)
                .setHostName("127.0.0.1")
                .setIPAddr("127.0.0.1")
                .setPort(9)
                .setVIPAddress("reader-test")
                .setDataCenterInfo(new MyDataCenterInfo(DataCenterInfo.Name.MyOwn))
                .setStatus(InstanceStatus.UP)
                .build();
    }
}
