package com.handigital.talenthiring.apigateway.config;

import com.handigital.talenthiring.apigateway.discovery.DiscoveryRoutingProperties;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Refuses to start the gateway in a discovery mode it does not support. Runs as
 * a {@link BeanFactoryPostProcessor}: after every property source is in place
 * and strictly before any singleton bean, so the Eureka client never starts,
 * and never contacts a registry, under a rejected configuration.
 *
 * <ul>
 *   <li>{@code eureka.client.register-with-eureka} must be {@code false}, always:
 *       the gateway only reads the registry. Spring Cloud's default is
 *       {@code true}, so a missing value is rejected too.</li>
 *   <li>{@code eureka.client.enabled} must be exactly {@code true} or
 *       {@code false}. Spring Cloud starts the client for every value but
 *       {@code false} (and when it is missing), while the authenticated registry
 *       client ({@link EurekaRegistryClientConfig}) applies only to {@code true}:
 *       {@code on}, {@code yes} or {@code 1} would start an unauthenticated client.</li>
 *   <li>With the client on: the registry credentials
 *       ({@code eureka-registry.username}/{@code password}) must be set, and every
 *       registry URL in {@code eureka.client.service-url.*} must be an
 *       {@code http}/{@code https} URL with a host and no user info (the Eureka
 *       client logs that URL), so credentials can only travel as a header.</li>
 *   <li>{@code gateway.discovery.enabled=true} needs the Eureka client on and a
 *       complete, valid allowlist ({@code gateway.discovery.routes.*}: every Java
 *       route with its service ID and allowed {@code host:port} pairs; see
 *       {@link DiscoveryRoutingProperties}). Off (the default), the routes keep
 *       their static {@code gateway.services.*} URLs.</li>
 * </ul>
 *
 * Messages name the property and never repeat its value.
 */
@Component
public class DiscoveryModeGuard implements BeanFactoryPostProcessor, EnvironmentAware {

    static final String EUREKA_ENABLED = "eureka.client.enabled";
    static final String EUREKA_REGISTER = "eureka.client.register-with-eureka";
    static final String EUREKA_SERVICE_URLS = "eureka.client.service-url";
    static final String DISCOVERY_ENABLED = "gateway.discovery.enabled";
    static final String REGISTRY_CREDENTIALS = "eureka-registry";
    static final String DISCOVERY_ROUTES = "gateway.discovery.routes";

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        check(environment);
    }

    /** Fails with every problem found. Never shows a value. */
    public static void check(Environment environment) {
        Binder binder = Binder.get(environment);
        List<String> problems = new ArrayList<>();

        if (!Boolean.FALSE.equals(bindBoolean(binder, EUREKA_REGISTER, problems))) {
            problems.add(EUREKA_REGISTER + " must be false: the gateway reads the registry and never registers");
        }

        String eurekaEnabled = bindString(binder, EUREKA_ENABLED);
        boolean clientOff = "false".equalsIgnoreCase(eurekaEnabled);
        boolean clientOn = "true".equalsIgnoreCase(eurekaEnabled);
        if (!clientOff && !clientOn) {
            problems.add(EUREKA_ENABLED + " must be exactly true or false (the Eureka client starts for any "
                    + "value but false, and when it is missing, but authenticates only for true)");
        }
        if (clientOn) {
            problems.addAll(bindCredentials(binder).problems());
            checkRegistryUrls(binder, problems);
        }

        Boolean discoveryEnabled = bindBoolean(binder, DISCOVERY_ENABLED, problems);
        if (discoveryEnabled != null && discoveryEnabled) {
            if (!clientOn) {
                problems.add(DISCOVERY_ENABLED + "=true needs " + EUREKA_ENABLED + "=true: discovered routes "
                        + "resolve their instances from the registry");
            }
            problems.addAll(bindDiscoveryRoutes(binder));
        }

        if (!problems.isEmpty()) {
            throw new IllegalStateException("Unsupported gateway discovery configuration: "
                    + String.join("; ", problems) + ". Values are not shown.");
        }
    }

    /** The allowlist's problems; it must be complete and valid before discovery routing may start. */
    private static List<String> bindDiscoveryRoutes(Binder binder) {
        try {
            Map<String, DiscoveryRoutingProperties.Route> routes = binder
                    .bind(DISCOVERY_ROUTES, Bindable.mapOf(String.class, DiscoveryRoutingProperties.Route.class))
                    .orElse(Map.of());
            return new DiscoveryRoutingProperties(true, routes).problems();
        } catch (BindException e) {
            return List.of(DISCOVERY_ROUTES + " could not be read");
        }
    }

    private static EurekaRegistryClientConfig.RegistryCredentials bindCredentials(Binder binder) {
        return new EurekaRegistryClientConfig.RegistryCredentials(
                bindString(binder, REGISTRY_CREDENTIALS + ".username"),
                bindString(binder, REGISTRY_CREDENTIALS + ".password"));
    }

    /** Each zone may list several URLs, comma-separated, as the Eureka client reads them. */
    private static void checkRegistryUrls(Binder binder, List<String> problems) {
        Map<String, String> zones;
        try {
            zones = binder.bind(EUREKA_SERVICE_URLS, Bindable.mapOf(String.class, String.class)).orElse(Map.of());
        } catch (BindException e) {
            problems.add(EUREKA_SERVICE_URLS + " could not be read");
            return;
        }
        if (zones.isEmpty()) {
            problems.add(EUREKA_SERVICE_URLS + ".defaultZone must be set");
        }
        zones.forEach((zone, urls) -> {
            String property = EUREKA_SERVICE_URLS + "." + zone;
            if (urls == null || urls.isBlank()) {
                problems.add(property + " must be set");
                return;
            }
            for (String url : urls.split(",")) {
                String problem = registryUrlProblem(url.trim());
                if (problem != null) {
                    problems.add(property + " " + problem);
                }
            }
        });
    }

    /** Why the URL is not acceptable, or null. Never includes the URL. */
    private static String registryUrlProblem(String url) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            return "is not a valid URL";
        }
        if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
            return "must be an http or https URL";
        }
        if (uri.getRawUserInfo() != null || uri.getRawAuthority() == null || uri.getRawAuthority().contains("@")) {
            return "must not carry credentials (user info); they are sent as a header from eureka-registry.*";
        }
        if (uri.getHost() == null || uri.getHost().isEmpty()) {
            return "must name a host";
        }
        return null;
    }

    /** Binds like Spring Boot; a value that is not a boolean is a problem, recorded without the value. */
    private static Boolean bindBoolean(Binder binder, String property, List<String> problems) {
        try {
            return binder.bind(property, Boolean.class).orElse(null);
        } catch (BindException e) {
            problems.add(property + " is not a boolean");
            return null;
        }
    }

    private static String bindString(Binder binder, String property) {
        try {
            return binder.bind(property, String.class).orElse(null);
        } catch (BindException e) {
            return null;
        }
    }
}
