package com.handigital.talenthiring.apigateway.error;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * The body of every error the gateway produces itself. Same fields as the
 * services' {@code ApiErrorResponse}, so the frontend's error handling reads
 * gateway and service errors alike. Errors returned by a service pass through
 * unchanged and never use this type.
 */
public record GatewayErrorResponse(
        OffsetDateTime timestamp,
        int status,
        String error,
        String message,
        String path,
        List<String> details) {

    public static GatewayErrorResponse of(int status, String error, String message, String path) {
        return new GatewayErrorResponse(OffsetDateTime.now(), status, error, message, path, List.of());
    }
}
