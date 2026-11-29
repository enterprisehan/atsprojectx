package com.handigital.talenthiring.apigateway.discovery;

import com.netflix.appinfo.InstanceInfo.InstanceStatus;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.netflix.eureka.EurekaServiceInstance;

import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Decides which discovered instances the gateway may send a request to. The
 * registry is not trusted: anyone holding a registry write account can add an
 * entry under any application name. An instance is admitted only if all of
 * these hold, and is otherwise ignored as if it were not registered:
 *
 * <ul>
 *   <li>it is registered under the route's service ID;</li>
 *   <li>it is UP (for a Eureka instance);</li>
 *   <li>it is plain {@code http}: no secure port, no other scheme;</li>
 *   <li>its host and port, parsed strictly ({@link HostPort}), are one of the
 *       route's allowlisted {@code host:port} pairs;</li>
 *   <li>its URI parses and has exactly that host and port, and no user info,
 *       path, query or fragment.</li>
 * </ul>
 *
 * An admitted instance is replaced by a new one built only from the allowlist
 * entry, so no value from the registry (host spelling, metadata, instance ID)
 * reaches a request URL.
 */
public final class DiscoveryAllowlist {

    /** One Java route: the service ID it resolves and the only addresses it may use. */
    public record ServiceRule(String routeId, String serviceId, Set<HostPort> allowed) {
    }

    /** The outcome for one instance: the admitted replacement, or why it was rejected (never a registry value). */
    public record Admission(ServiceInstance admitted, String rejection) {

        static Admission admit(ServiceInstance instance) {
            return new Admission(instance, null);
        }

        static Admission reject(String reason) {
            return new Admission(null, reason);
        }

        public boolean isAdmitted() {
            return admitted != null;
        }
    }

    private final Map<String, ServiceRule> byRoute;
    private final Map<String, ServiceRule> byServiceId;

    DiscoveryAllowlist(Map<String, ServiceRule> byRoute) {
        this.byRoute = Map.copyOf(byRoute);
        this.byServiceId = byRoute.values().stream()
                .collect(Collectors.toUnmodifiableMap(ServiceRule::serviceId, rule -> rule));
    }

    public Optional<ServiceRule> forRoute(String routeId) {
        return Optional.ofNullable(byRoute.get(routeId));
    }

    public Optional<ServiceRule> forServiceId(String serviceId) {
        return serviceId == null ? Optional.empty()
                : Optional.ofNullable(byServiceId.get(serviceId.toLowerCase(Locale.ROOT)));
    }

    /** Checks one discovered instance against the rule for {@code serviceId}. Never throws. */
    public Admission admit(String serviceId, ServiceInstance instance) {
        Optional<ServiceRule> found = forServiceId(serviceId);
        if (found.isEmpty()) {
            return Admission.reject("no allowlist for this service ID");
        }
        ServiceRule rule = found.get();
        if (instance == null) {
            return Admission.reject("no instance");
        }
        try {
            return check(rule, instance);
        } catch (RuntimeException e) {
            // A registry entry odd enough to make the instance's own accessors fail.
            return Admission.reject("malformed instance");
        }
    }

    private static Admission check(ServiceRule rule, ServiceInstance instance) {
        if (!rule.serviceId().equalsIgnoreCase(String.valueOf(instance.getServiceId()))) {
            return Admission.reject("registered under another service ID");
        }
        if (instance instanceof EurekaServiceInstance eureka
                && eureka.getInstanceInfo().getStatus() != InstanceStatus.UP) {
            return Admission.reject("not UP");
        }
        if (instance.isSecure()) {
            return Admission.reject("secure (https) instances are not supported");
        }
        Optional<HostPort> address = HostPort.of(instance.getHost(), String.valueOf(instance.getPort()));
        if (address.isEmpty()) {
            return Admission.reject("malformed host or port");
        }
        if (!rule.allowed().contains(address.get())) {
            return Admission.reject("host and port not allowlisted");
        }
        URI uri;
        try {
            uri = instance.getUri();
        } catch (RuntimeException e) {
            return Admission.reject("malformed instance URI");
        }
        if (uri == null || !"http".equalsIgnoreCase(uri.getScheme())) {
            return Admission.reject("scheme is not http");
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !(uri.getRawPath() == null || uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))
                || !(address.get().host() + ":" + address.get().port())
                        .equalsIgnoreCase(String.valueOf(uri.getRawAuthority()))) {
            return Admission.reject("instance URI does not match its host and port");
        }
        HostPort allowed = address.get();
        return Admission.admit(new DefaultServiceInstance(rule.routeId() + "@" + allowed, rule.serviceId(),
                allowed.host(), allowed.port(), false));
    }
}
