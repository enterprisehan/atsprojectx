package com.handigital.talenthiring.apigateway.discovery;

import com.netflix.appinfo.DataCenterInfo;
import com.netflix.appinfo.InstanceInfo;
import com.netflix.appinfo.InstanceInfo.InstanceStatus;
import com.netflix.appinfo.MyDataCenterInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.netflix.eureka.EurekaServiceInstance;
import reactor.core.publisher.Flux;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DiscoveryAllowlistTest {

    private static final DiscoveryAllowlist ALLOWLIST = allowlist();

    private static DiscoveryAllowlist allowlist() {
        Map<String, DiscoveryRoutingProperties.Route> routes = new LinkedHashMap<>();
        DiscoveryRoutingProperties.JAVA_ROUTES.forEach(route -> routes.put(route,
                new DiscoveryRoutingProperties.Route(route + "-service", List.of(route + "-service:8080"))));
        routes.put("candidate", new DiscoveryRoutingProperties.Route("candidate-service",
                List.of("candidate-service:8083", "candidate-service-2:8083")));
        return new DiscoveryRoutingProperties(true, routes).allowlist();
    }

    private static InstanceInfo.Builder eureka(String app, String host, int port) {
        return InstanceInfo.Builder.newBuilder()
                .setAppName(app)
                .setInstanceId(app + ":" + host + ":" + port)
                .setHostName(host)
                .setIPAddr("10.0.0.1")
                .setPort(port)
                .enablePort(InstanceInfo.PortType.UNSECURE, true)
                .setVIPAddress("candidate-service")
                .setDataCenterInfo(new MyDataCenterInfo(DataCenterInfo.Name.MyOwn))
                .setStatus(InstanceStatus.UP);
    }

    private static DiscoveryAllowlist.Admission admit(InstanceInfo.Builder instance) {
        return ALLOWLIST.admit("candidate-service", new EurekaServiceInstance(instance.build()));
    }

    @Test
    void anAllowlistedUpInstanceIsAdmittedAsAFreshCopy() {
        InstanceInfo info = eureka("CANDIDATE-SERVICE", "Candidate-Service", 8083)
                .setMetadata(Map.of("management.port", "9999", "secure", "true")).build();

        DiscoveryAllowlist.Admission admission = ALLOWLIST.admit("candidate-service", new EurekaServiceInstance(info));

        assertThat(admission.isAdmitted()).isTrue();
        ServiceInstance admitted = admission.admitted();
        assertThat(admitted).isInstanceOf(DefaultServiceInstance.class);
        assertThat(admitted.getHost()).isEqualTo("candidate-service");
        assertThat(admitted.getPort()).isEqualTo(8083);
        assertThat(admitted.isSecure()).isFalse();
        assertThat(admitted.getMetadata()).isEmpty();
        assertThat(admitted.getUri()).isEqualTo(URI.create("http://candidate-service:8083"));
        assertThat(admitted.getInstanceId()).doesNotContain("10.0.0.1");
    }

    @Test
    void everyAllowlistedPairIsAdmitted() {
        assertThat(admit(eureka("CANDIDATE-SERVICE", "candidate-service-2", 8083)).isAdmitted()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"evil.example", "candidate-service.evil.example", "localhost", "10.0.0.1",
            "candidate-service-3", "user@candidate-service", "candidate-service/x", "candidate-service:8083",
            "candidate-service#x", "candidate-service ", "", "[::1]", "candidate%2dservice", "candidate_service"})
    void anyOtherHostIsRejected(String host) {
        DiscoveryAllowlist.Admission admission = admit(eureka("CANDIDATE-SERVICE", host, 8083));

        assertThat(admission.isAdmitted()).as(host).isFalse();
        assertThat(admission.rejection()).doesNotContain(host.isEmpty() ? "\u0000" : host);
    }

    @ParameterizedTest
    @ValueSource(ints = {8084, 80, 443, 1, 65535})
    void anyOtherPortIsRejected(int port) {
        assertThat(admit(eureka("CANDIDATE-SERVICE", "candidate-service", port)).isAdmitted()).isFalse();
    }

    @Test
    void secureInstancesAreRejected() {
        InstanceInfo.Builder secure = eureka("CANDIDATE-SERVICE", "candidate-service", 8083)
                .setSecurePort(8083)
                .enablePort(InstanceInfo.PortType.SECURE, true);

        assertThat(admit(secure).rejection()).contains("secure");
    }

    @ParameterizedTest
    @ValueSource(strings = {"DOWN", "STARTING", "OUT_OF_SERVICE", "UNKNOWN"})
    void instancesThatAreNotUpAreRejected(String status) {
        InstanceInfo.Builder instance = eureka("CANDIDATE-SERVICE", "candidate-service", 8083)
                .setStatus(InstanceStatus.valueOf(status));

        assertThat(admit(instance).rejection()).isEqualTo("not UP");
    }

    @Test
    void anInstanceOfAnotherServiceIsRejectedEvenAtAnAllowlistedAddress() {
        assertThat(admit(eureka("JOB-SERVICE", "candidate-service", 8083)).rejection())
                .isEqualTo("registered under another service ID");
    }

    @Test
    void anotherRoutesAllowlistDoesNotCount() {
        assertThat(admit(eureka("CANDIDATE-SERVICE", "job-service", 8080)).isAdmitted()).isFalse();
    }

    @Test
    void plainServiceInstancesAreCheckedTheSameWay() {
        assertThat(ALLOWLIST.admit("candidate-service",
                new DefaultServiceInstance("x", "candidate-service", "candidate-service", 8083, false)).isAdmitted())
                .isTrue();
        assertThat(ALLOWLIST.admit("candidate-service",
                new DefaultServiceInstance("x", "candidate-service", "candidate-service", 8083, true)).isAdmitted())
                .isFalse();
    }

    @Test
    void anInstanceWhoseUriDoesNotMatchItsHostIsRejected() {
        ServiceInstance mismatched = new DefaultServiceInstance("x", "candidate-service", "candidate-service", 8083,
                false) {
            @Override
            public URI getUri() {
                return URI.create("http://evil.example:8083/");
            }
        };
        ServiceInstance withUserInfo = new DefaultServiceInstance("x", "candidate-service", "candidate-service", 8083,
                false) {
            @Override
            public URI getUri() {
                return URI.create("http://u:p@candidate-service:8083");
            }
        };
        ServiceInstance otherScheme = new DefaultServiceInstance("x", "candidate-service", "candidate-service", 8083,
                false) {
            @Override
            public URI getUri() {
                return URI.create("ftp://candidate-service:8083");
            }
        };
        ServiceInstance throwing = new DefaultServiceInstance("x", "candidate-service", "candidate-service", 8083,
                false) {
            @Override
            public URI getUri() {
                throw new IllegalArgumentException("bad");
            }
        };

        assertThat(ALLOWLIST.admit("candidate-service", mismatched).isAdmitted()).isFalse();
        assertThat(ALLOWLIST.admit("candidate-service", withUserInfo).isAdmitted()).isFalse();
        assertThat(ALLOWLIST.admit("candidate-service", otherScheme).rejection()).isEqualTo("scheme is not http");
        assertThat(ALLOWLIST.admit("candidate-service", throwing).rejection()).isEqualTo("malformed instance URI");
    }

    @Test
    void nullsAndUnknownServicesAreRejectedWithoutThrowing() {
        assertThat(ALLOWLIST.admit("candidate-service", null).isAdmitted()).isFalse();
        assertThat(ALLOWLIST.admit("legacy", new DefaultServiceInstance("x", "legacy", "legacy-api", 8000, false))
                .rejection()).isEqualTo("no allowlist for this service ID");
        assertThat(ALLOWLIST.admit(null, null).isAdmitted()).isFalse();
    }

    @Test
    void theSupplierKeepsOnlyAdmittedCopiesInOrder() {
        ServiceInstance valid1 = new EurekaServiceInstance(eureka("CANDIDATE-SERVICE", "candidate-service", 8083).build());
        ServiceInstance poisoned = new EurekaServiceInstance(eureka("CANDIDATE-SERVICE", "evil.example", 8083).build());
        ServiceInstance valid2 = new EurekaServiceInstance(eureka("CANDIDATE-SERVICE", "candidate-service-2", 8083).build());
        var delegate = new org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier() {
            @Override
            public String getServiceId() {
                return "candidate-service";
            }

            @Override
            public Flux<List<ServiceInstance>> get() {
                return Flux.just(List.of(valid1, poisoned, valid2));
            }
        };

        List<ServiceInstance> admitted = new AllowlistServiceInstanceListSupplier(delegate, ALLOWLIST).get().blockFirst();

        assertThat(admitted).extracting(ServiceInstance::getHost).containsExactly("candidate-service", "candidate-service-2");
        assertThat(admitted).allMatch(DefaultServiceInstance.class::isInstance);
    }
}
