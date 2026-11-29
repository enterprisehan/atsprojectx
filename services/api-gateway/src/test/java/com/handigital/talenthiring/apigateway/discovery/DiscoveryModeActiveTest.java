package com.handigital.talenthiring.apigateway.discovery;

import com.handigital.talenthiring.apigateway.support.DiscoveryMode;
import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves that {@link DiscoveryMode} really runs the gateway in discovery mode,
 * so the *DiscoveryModeTest variants test discovery and not static routing:
 * the resolver exists, the Java routes' static URLs point nowhere, and the
 * legacy route keeps its static stub.
 */
@DiscoveryMode
class DiscoveryModeActiveTest extends GatewayIntegrationTest {

    @Autowired
    ApplicationContext context;

    @Test
    void discoveryRoutingIsActiveAndStaticJavaUrlsPointNowhere() {
        assertThat(context.getBeansOfType(DiscoveredUpstreams.class)).hasSize(1);
        assertThat(context.getBeansOfType(DiscoveryAllowlist.class)).hasSize(1);
        for (String route : DiscoveryRoutingProperties.JAVA_ROUTES) {
            assertThat(context.getEnvironment().getProperty("gateway.services." + route))
                    .as(route).isEqualTo("http://127.0.0.1:9");
        }
        assertThat(context.getEnvironment().getProperty("gateway.services.legacy")).isEqualTo(LEGACY.url());
    }

    @Test
    void aJavaRouteStillReachesItsStubThroughTheRegistry() {
        assertThat(send("GET", "/api/v1/candidates/12").statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly("candidate");
    }
}
