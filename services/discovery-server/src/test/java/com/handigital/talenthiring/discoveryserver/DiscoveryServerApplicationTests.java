package com.handigital.talenthiring.discoveryserver;

import com.netflix.eureka.cluster.PeerEurekaNodes;
import com.netflix.eureka.registry.PeerAwareInstanceRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.netflix.eureka.EurekaClientConfigBean;
import org.springframework.cloud.netflix.eureka.server.EnableEurekaServer;
import org.springframework.cloud.netflix.eureka.server.EurekaServerBootstrap;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class DiscoveryServerApplicationTests {

    @Autowired
    ApplicationContext context;

    @Autowired
    Environment environment;

    @DynamicPropertySource
    static void credentials(DynamicPropertyRegistry registry) {
        TestCredentials.register(registry);
    }

    @Test
    void contextLoads() {
    }

    @Test
    void applicationNameIsConfigured() {
        assertThat(environment.getProperty("spring.application.name")).isEqualTo("discovery-server");
    }

    @Test
    void applicationYamlDefaultsToPort8761OnLoopback() throws IOException {
        StandardEnvironment yamlOnly = applicationYamlOnly();

        assertThat(yamlOnly.getProperty("server.port")).isEqualTo("8761");
        assertThat(yamlOnly.getProperty("server.address")).isEqualTo("127.0.0.1");
    }

    @Test
    void applicationYamlHasNoDefaultCredentials() throws IOException {
        StandardEnvironment yamlOnly = applicationYamlOnly();

        for (String account : new String[] {"client", "dashboard"}) {
            assertThat(yamlOnly.getProperty("discovery-server.security." + account + ".username")).isEmpty();
            assertThat(yamlOnly.getProperty("discovery-server.security." + account + ".password")).isEmpty();
        }
    }

    @Test
    void eurekaServerIsEnabled() {
        assertThat(DiscoveryServerApplication.class).hasAnnotation(EnableEurekaServer.class);
        // Present only when the annotation has switched on the server auto-configuration.
        assertThat(context.getBeansOfType(EurekaServerBootstrap.class)).hasSize(1);
        assertThat(context.getBeansOfType(PeerAwareInstanceRegistry.class)).hasSize(1);
    }

    @Test
    void selfRegistrationAndRegistryFetchingAreDisabled() {
        EurekaClientConfigBean clientConfig = context.getBean(EurekaClientConfigBean.class);

        assertThat(clientConfig.shouldRegisterWithEureka()).isFalse();
        assertThat(clientConfig.shouldFetchRegistry()).isFalse();
    }

    @Test
    void standaloneServerHasNoReplicationPeers() {
        // Otherwise it would replicate every registration to itself through localhost, without credentials.
        assertThat(context.getBean(PeerEurekaNodes.class).getPeerEurekaNodes()).isEmpty();
    }

    @Test
    void registryStartsEmpty() {
        assertThat(context.getBean(PeerAwareInstanceRegistry.class).getSortedApplications()).isEmpty();
    }

    /**
     * application.yaml alone, without OS environment variables or system properties,
     * so DISCOVERY_SERVER_* or SERVER_PORT in the shell cannot change the result.
     */
    private static StandardEnvironment applicationYamlOnly() throws IOException {
        StandardEnvironment yamlOnly = new StandardEnvironment();
        MutablePropertySources sources = yamlOnly.getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        new YamlPropertySourceLoader()
                .load("application.yaml", new ClassPathResource("application.yaml"))
                .forEach(sources::addLast);
        return yamlOnly;
    }

}
