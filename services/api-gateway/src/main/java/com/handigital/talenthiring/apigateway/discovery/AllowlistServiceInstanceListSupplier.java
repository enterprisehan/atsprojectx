package com.handigital.talenthiring.apigateway.discovery;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.Request;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The load balancer's view of a service: the discovered instances, minus every
 * instance {@link DiscoveryAllowlist} rejects, each admitted one replaced by its
 * allowlist-built copy. Round robin then only ever chooses among admitted
 * instances, so a poisoned registry entry can neither receive a request nor
 * crowd out a valid instance.
 *
 * <p>A rejection is logged at WARN with the service ID and the reason, at most
 * once a minute per service and reason. The rejected host, port and instance ID
 * are never logged: they are registry data anyone with a write account controls.
 */
public final class AllowlistServiceInstanceListSupplier implements ServiceInstanceListSupplier {

    private static final Logger log = LoggerFactory.getLogger(AllowlistServiceInstanceListSupplier.class);
    private static final Duration LOG_INTERVAL = Duration.ofMinutes(1);

    private final ServiceInstanceListSupplier delegate;
    private final DiscoveryAllowlist allowlist;
    private final Map<String, Long> lastLogged = new ConcurrentHashMap<>();

    public AllowlistServiceInstanceListSupplier(ServiceInstanceListSupplier delegate, DiscoveryAllowlist allowlist) {
        this.delegate = delegate;
        this.allowlist = allowlist;
    }

    @Override
    public String getServiceId() {
        return delegate.getServiceId();
    }

    @Override
    public Flux<List<ServiceInstance>> get() {
        return delegate.get().map(this::admitted);
    }

    @Override
    @SuppressWarnings("rawtypes") // ServiceInstanceListSupplier declares the raw type.
    public Flux<List<ServiceInstance>> get(Request request) {
        return delegate.get(request).map(this::admitted);
    }

    List<ServiceInstance> admitted(List<ServiceInstance> discovered) {
        List<ServiceInstance> admitted = new ArrayList<>(discovered.size());
        for (ServiceInstance instance : discovered) {
            DiscoveryAllowlist.Admission admission = allowlist.admit(getServiceId(), instance);
            if (admission.isAdmitted()) {
                admitted.add(admission.admitted());
            } else {
                logRejection(admission.rejection());
            }
        }
        return List.copyOf(admitted);
    }

    private void logRejection(String reason) {
        String key = getServiceId() + "|" + reason;
        long now = System.nanoTime();
        Long previous = lastLogged.get(key);
        if (previous == null || now - previous >= LOG_INTERVAL.toNanos()) {
            lastLogged.put(key, now);
            log.warn("Ignored a discovered instance: service={} reason={}", getServiceId(), reason);
        }
    }
}
