package com.handigital.talenthiring.apigateway.logging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.ServletException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.springframework.web.servlet.function.RequestPredicates.POST;

/**
 * Functional RouterFunction for /api/v1/logs/frontend.
 * Ordered before general fallback routes so it captures frontend telemetry intake directly.
 */
@Configuration(proxyBeanMethods = false)
public class FrontendLogRouteConfiguration {

    private static final int MAX_PAYLOAD_BYTES = 32 * 1024; // 32 KB

    @Bean
    @Order(10) // Higher precedence than service routes and fallback routes
    public RouterFunction<ServerResponse> frontendLogRoute(FrontendLogForwarder forwarder, ObjectMapper objectMapper) {
        return RouterFunctions.route(POST("/api/v1/logs/frontend"), request -> handleLog(request, forwarder, objectMapper));
    }

    private static ServerResponse handleLog(ServerRequest request, FrontendLogForwarder forwarder, ObjectMapper objectMapper) {
        try {
            String rawBody = request.body(String.class);
            if (rawBody == null || rawBody.isBlank()) {
                return ServerResponse.status(HttpStatus.BAD_REQUEST)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("error", "Empty body"));
            }

            byte[] bytes = rawBody.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_PAYLOAD_BYTES) {
                return ServerResponse.status(HttpStatus.PAYLOAD_TOO_LARGE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("error", "Payload exceeds 32 KB limit"));
            }

            FrontendLogEvent event;
            try {
                event = objectMapper.readValue(rawBody, FrontendLogEvent.class);
            } catch (JsonProcessingException e) {
                return ServerResponse.status(HttpStatus.BAD_REQUEST)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("error", "Malformed JSON"));
            }

            // Asynchronously process and forward
            forwarder.processAndForward(event);

            return ServerResponse.status(HttpStatus.ACCEPTED).build();
        } catch (ServletException | IOException e) {
            return ServerResponse.status(HttpStatus.BAD_REQUEST)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("error", e.getMessage()));
        }
    }
}
