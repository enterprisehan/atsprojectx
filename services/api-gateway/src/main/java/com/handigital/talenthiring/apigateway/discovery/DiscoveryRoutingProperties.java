package com.handigital.talenthiring.apigateway.discovery;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Discovery-based routing, bound from {@code gateway.discovery.*}. With
 * {@code enabled=true} every Java route resolves its upstream from the Eureka
 * registry, under its {@code service-id}, and may use only a discovered instance
 * whose host and port are in its {@code instances} allowlist. The legacy and AI
 * routes are never discovered: neither is registered with Eureka, and they keep
 * {@code gateway.services.legacy} and {@code gateway.services.ai}.
 *
 * <p>The configuration is explicit and fails closed: with discovery on, every
 * Java route must be present with a valid service ID and at least one valid
 * {@code host:port}; anything missing, malformed or unknown stops startup
 * ({@link #problems()}, checked by DiscoveryModeGuard before any bean exists).
 */
@ConfigurationProperties("gateway.discovery")
public record DiscoveryRoutingProperties(boolean enabled, Map<String, Route> routes) {

    /**
     * The routes that may be discovered: every Java service route, in route order.
     * Not "legacy" or "ai": neither registers with Eureka, both keep a fixed URL.
     */
    public static final List<String> JAVA_ROUTES =
            List.of("auth", "job", "candidate", "application", "document", "interview", "offer", "audit");

    static final String PREFIX = "gateway.discovery.routes";

    /** Eureka application names as the services register them (spring.application.name). */
    private static final Pattern SERVICE_ID = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?");

    public record Route(String serviceId, List<String> instances) {
    }

    /** Every problem found, naming the property. Never repeats a value. */
    public List<String> problems() {
        List<String> problems = new ArrayList<>();
        Map<String, Route> configured = routes == null ? Map.of() : routes;
        Map<String, String> routeByServiceId = new HashMap<>();

        for (String routeId : JAVA_ROUTES) {
            String property = PREFIX + "." + routeId;
            Route route = configured.get(routeId);
            if (route == null) {
                problems.add(property + " is missing: every Java route needs a service-id and instances");
                continue;
            }
            String serviceId = route.serviceId();
            if (serviceId == null || !SERVICE_ID.matcher(serviceId.toLowerCase(Locale.ROOT)).matches()) {
                problems.add(property + ".service-id must be a service name (letters, digits, inner hyphens)");
            } else {
                String previous = routeByServiceId.putIfAbsent(serviceId.toLowerCase(Locale.ROOT), routeId);
                if (previous != null) {
                    problems.add(property + ".service-id must differ from " + PREFIX + "." + previous + ".service-id");
                }
            }
            List<String> instances = route.instances() == null ? List.of() : route.instances();
            if (instances.isEmpty()) {
                problems.add(property + ".instances must list at least one host:port");
            }
            for (int i = 0; i < instances.size(); i++) {
                if (HostPort.parse(instances.get(i)).isEmpty()) {
                    problems.add(property + ".instances[" + i + "] must be host:port (a host name or IPv4 "
                            + "address and a port; no scheme, user info or path)");
                }
            }
        }
        for (String routeId : configured.keySet()) {
            if (!JAVA_ROUTES.contains(routeId)) {
                problems.add(PREFIX + "." + routeId + " is not a discoverable route"
                        + switch (routeId) {
                            case "legacy" -> " (legacy stays on gateway.services.legacy)";
                            case "ai" -> " (ai stays on gateway.services.ai)";
                            default -> "";
                        });
            }
        }
        return problems;
    }

    /** The validated allowlist; fails, naming every problem, unless {@link #problems()} is empty. */
    public DiscoveryAllowlist allowlist() {
        List<String> problems = problems();
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Discovery routing is not configured correctly: "
                    + String.join("; ", problems) + ". Values are not shown.");
        }
        Map<String, DiscoveryAllowlist.ServiceRule> rules = new LinkedHashMap<>();
        for (String routeId : JAVA_ROUTES) {
            Route route = routes.get(routeId);
            Set<HostPort> allowed = new LinkedHashSet<>();
            route.instances().forEach(entry -> HostPort.parse(entry).ifPresent(allowed::add));
            rules.put(routeId, new DiscoveryAllowlist.ServiceRule(routeId,
                    route.serviceId().toLowerCase(Locale.ROOT), Set.copyOf(allowed)));
        }
        return new DiscoveryAllowlist(rules);
    }
}
