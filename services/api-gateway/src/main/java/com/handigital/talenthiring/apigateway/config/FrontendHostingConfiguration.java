package com.handigital.talenthiring.apigateway.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;

/**
 * Serves the built React app (the contents of {@code frontend/dist}) from the
 * gateway itself, so browser and API share one origin and no separate web
 * server or reverse proxy sits in front of the API. Enabled only when
 * {@code gateway.frontend.location} ({@code GATEWAY_FRONTEND_LOCATION}) is set,
 * e.g. {@code file:/app/frontend/}.
 *
 * <ul>
 *   <li>An existing file is served (path traversal is rejected by Spring's
 *       resource lookup). Files under {@code /assets/} carry content hashes and
 *       are cached for a year; everything else, notably {@code index.html}, is
 *       {@code no-cache} so a new build is picked up at once.</li>
 *   <li>A path without a file extension is a client-side route and gets
 *       {@code index.html} (the SPA uses the HTML5 history router).</li>
 *   <li>{@code /api}, {@code /internal}, {@code /actuator} and {@code /error}
 *       are never served from here; they keep their routes and JSON 404s.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "gateway.frontend", name = "location")
public class FrontendHostingConfiguration {

    private static final String[] RESERVED_PREFIXES = {"/api", "/internal", "/actuator", "/error"};

    @Bean
    @Order(0)
    public RouterFunction<ServerResponse> frontendRoutes(ResourceLoader resourceLoader,
            Environment environment) {
        String configured = environment.getRequiredProperty("gateway.frontend.location");
        Resource root = resourceLoader.getResource(configured.endsWith("/") ? configured : configured + "/");
        Resource index = relative(root, "index.html");
        if (!index.isReadable()) {
            throw new IllegalStateException(
                    "gateway.frontend.location has no readable index.html: " + configured);
        }
        Function<ServerRequest, Optional<Resource>> files = RouterFunctions.resourceLookupFunction("/**", root);

        return RouterFunctions.resources(request -> {
            String path = request.path();
            if (isReserved(path)) {
                return Optional.empty();
            }
            Optional<Resource> file = files.apply(request);
            if (file.isPresent()) {
                return file;
            }
            return isClientRoute(path) ? Optional.of(index) : Optional.empty();
        }, FrontendHostingConfiguration::headers);
    }

    private static void headers(Resource resource, HttpHeaders headers) {
        headers.setCacheControl(isHashedAsset(resource)
                ? CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable()
                : CacheControl.noCache());
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("X-Frame-Options", "SAMEORIGIN");
        headers.set("Referrer-Policy", "strict-origin-when-cross-origin");
    }

    private static boolean isHashedAsset(Resource resource) {
        try {
            return resource.getURL().getPath().contains("/assets/");
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean isReserved(String path) {
        for (String prefix : RESERVED_PREFIXES) {
            if (path.equals(prefix) || path.startsWith(prefix + "/")) {
                return true;
            }
        }
        return false;
    }

    /** {@code /candidates/12} is a route; {@code /favicon.ico} is a (missing) file. */
    private static boolean isClientRoute(String path) {
        String last = path.substring(path.lastIndexOf('/') + 1);
        return !last.contains(".");
    }

    private static Resource relative(Resource root, String name) {
        try {
            return root.createRelative(name);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
