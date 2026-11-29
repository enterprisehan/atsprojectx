package com.handigital.talenthiring.apigateway.discovery;

import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;

/**
 * The load balancer child context's instance source for every discovered
 * route: the discovery client's instances, through the allowlist, and NO
 * load-balancer cache.
 *
 * <p>No cache, deliberately. The discovery client already answers from the
 * Eureka client's in-memory copy of the registry (no network call per
 * request), so a cache here would only add a second layer of staleness (Spring
 * Cloud's default is 35 s) on top of the registry refresh interval, for no
 * saving. The allowlist check per request is a few string comparisons. How old
 * an instance list can be is therefore set by
 * {@code eureka.client.registry-fetch-interval-seconds} alone (see application.yaml).
 *
 * <p>Not a {@code @Configuration}: Spring Cloud LoadBalancer registers it in each
 * service's child context ({@code @LoadBalancerClients(defaultConfiguration)} in
 * {@link DiscoveryRoutingConfiguration}); component scanning must not pick it up
 * for the main context.
 */
public class DiscoveryLoadBalancerConfiguration {

    @Bean
    public ServiceInstanceListSupplier allowlistedServiceInstanceListSupplier(ConfigurableApplicationContext context,
                                                                             DiscoveryAllowlist allowlist) {
        ServiceInstanceListSupplier discovered = ServiceInstanceListSupplier.builder()
                .withBlockingDiscoveryClient()
                .build(context);
        return new AllowlistServiceInstanceListSupplier(discovered, allowlist);
    }
}
