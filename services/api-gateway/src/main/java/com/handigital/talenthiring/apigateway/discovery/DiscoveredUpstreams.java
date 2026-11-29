package com.handigital.talenthiring.apigateway.discovery;

import com.handigital.talenthiring.apigateway.error.UpstreamFailureResponses;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.ServerResponse;

import java.net.URI;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;

/**
 * Per-request upstream resolution for a discovered route: the load balancer
 * chooses among the admitted instances ({@link AllowlistServiceInstanceListSupplier}),
 * the choice is checked against the allowlist once more, and the request goes
 * to {@code http://<allowlisted host>:<port>} through the same {@code uri()}
 * step the static routes use, so path and query are forwarded exactly as there.
 *
 * <p>Used instead of Spring Cloud Gateway's {@code lb()} filter, which answers
 * a missing instance with a bare 503 exception (not the gateway's JSON error)
 * and builds the URL from the registry's instance. Here no admitted instance
 * means the route's fixed JSON 502 ({@link UpstreamFailureResponses}, cause
 * {@link NoEligibleInstanceException}), and nothing of the request (cookies,
 * Authorization, body) is sent anywhere.
 */
public final class DiscoveredUpstreams {

    private final LoadBalancerClient loadBalancer;
    private final DiscoveryAllowlist allowlist;

    public DiscoveredUpstreams(LoadBalancerClient loadBalancer, DiscoveryAllowlist allowlist) {
        this.loadBalancer = loadBalancer;
        this.allowlist = allowlist;
    }

    /** The resolving filter for one Java route; fails at startup for a route without an allowlist. */
    public HandlerFilterFunction<ServerResponse, ServerResponse> resolver(String routeId) {
        DiscoveryAllowlist.ServiceRule rule = allowlist.forRoute(routeId)
                .orElseThrow(() -> new IllegalStateException("No discovery allowlist for route " + routeId));
        return (request, next) -> {
            ServiceInstance chosen;
            try {
                chosen = loadBalancer.choose(rule.serviceId());
            } catch (RuntimeException e) {
                chosen = null;
            }
            // Defence in depth: whatever the load balancer returned must pass the allowlist itself.
            DiscoveryAllowlist.Admission admission = allowlist.admit(rule.serviceId(), chosen);
            if (!admission.isAdmitted()) {
                // Answered here, not thrown: the same fixed 502 a refused connection gets.
                return UpstreamFailureResponses.from(routeId, new NoEligibleInstanceException(), request);
            }
            ServiceInstance target = admission.admitted();
            URI base = URI.create("http://" + target.getHost() + ":" + target.getPort());
            return next.handle(uri(base).apply(request));
        };
    }
}
