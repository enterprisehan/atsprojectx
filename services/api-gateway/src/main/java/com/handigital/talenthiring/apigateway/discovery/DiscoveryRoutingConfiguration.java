package com.handigital.talenthiring.apigateway.discovery;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.loadbalancer.annotation.LoadBalancerClients;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Discovery-based routing, only with {@code gateway.discovery.enabled=true}
 * (DiscoveryModeGuard has then already required the Eureka client, its
 * read-only credentials and a valid allowlist). Without it nothing here
 * exists, the {@code @LoadBalancerClients} import included, and every route
 * keeps its static upstream.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(value = "gateway.discovery.enabled", havingValue = "true")
@EnableConfigurationProperties(DiscoveryRoutingProperties.class)
@LoadBalancerClients(defaultConfiguration = DiscoveryLoadBalancerConfiguration.class)
public class DiscoveryRoutingConfiguration {

    @Bean
    public DiscoveryAllowlist discoveryAllowlist(DiscoveryRoutingProperties properties) {
        return properties.allowlist();
    }

    @Bean
    public DiscoveredUpstreams discoveredUpstreams(LoadBalancerClient loadBalancer, DiscoveryAllowlist allowlist) {
        return new DiscoveredUpstreams(loadBalancer, allowlist);
    }
}
