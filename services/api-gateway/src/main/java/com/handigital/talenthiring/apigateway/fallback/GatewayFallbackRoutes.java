package com.handigital.talenthiring.apigateway.fallback;

import com.handigital.talenthiring.apigateway.error.GatewayErrorResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import static org.springframework.web.servlet.function.RequestPredicates.path;

/**
 * Requests no service route matched, answered by the gateway itself with a JSON
 * 404. Ordered last so the service routes always win.
 *
 * <ul>
 *   <li>{@code /internal/**}: service-to-service endpoints (including
 *       Notification Service's only endpoint) are never exposed at the edge.</li>
 *   <li>{@code /api/**}: an API area not migrated to Java yet. There is no
 *       fallback to the legacy Python backend.</li>
 *   <li>Everything else, including {@code /actuator/**}, which exists only on
 *       the management port. {@code /error} is left to Spring Boot.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
public class GatewayFallbackRoutes {

    static final String NOT_FOUND = "NOT_FOUND";
    static final String ENDPOINT_NOT_MIGRATED = "ENDPOINT_NOT_MIGRATED";

    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    public RouterFunction<ServerResponse> unmatchedRequestRoutes() {
        return RouterFunctions.route()
                .route(path("/internal/**"), request -> notFound(request, NOT_FOUND, "Not found."))
                .route(path("/api/**"), request -> notFound(request, ENDPOINT_NOT_MIGRATED,
                        "This endpoint has not been migrated to the Java services yet."))
                .route(path("/error").negate(), request -> notFound(request, NOT_FOUND, "Not found."))
                .build();
    }

    private static ServerResponse notFound(ServerRequest request, String error, String message) {
        return ServerResponse.status(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON)
                .body(GatewayErrorResponse.of(HttpStatus.NOT_FOUND.value(), error, message, request.path()));
    }
}
