package com.handigital.talenthiring.apigateway.logging;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Dispatches validated and sanitized frontend telemetry to Grafana Alloy's Loki push receiver.
 * Adheres strictly to Section 2.5:
 * - Authoritative single-Instant.now() nanosecond timestamp calculation.
 * - Non-blocking asynchronous bounded queue execution.
 * - HTTP client with 3s connect timeout and 5s request timeout.
 * - Dedicated ForwarderLogger that is never ingested into frontend intake.
 * - Micrometer counters: gateway.frontend.logs.received, gateway.frontend.logs.forwarded, gateway.frontend.logs.forwarding_failed.
 */
@Service
public class FrontendLogForwarder {

    private static final Logger log = LoggerFactory.getLogger(FrontendLogForwarder.class);

    private final String alloyPushUrl;
    private final Executor executor;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    private final Counter receivedCounter;
    private final Counter forwardedCounter;
    private final Counter failedCounter;

    private final AtomicLong lastErrorLogTime = new AtomicLong(0);

    public FrontendLogForwarder(
            @Value("${gateway.logging.alloy-push-url:http://alloy:3101/loki/api/v1/push}") String alloyPushUrl,
            @Qualifier("frontendLogForwarderExecutor") Executor executor,
            MeterRegistry meterRegistry,
            ObjectMapper objectMapper) {
        this.alloyPushUrl = alloyPushUrl;
        this.executor = executor;
        this.objectMapper = objectMapper;

        this.receivedCounter = meterRegistry.counter("gateway.frontend.logs.received");
        this.forwardedCounter = meterRegistry.counter("gateway.frontend.logs.forwarded");
        this.failedCounter = meterRegistry.counter("gateway.frontend.logs.forwarding_failed");

        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public void processAndForward(FrontendLogEvent rawEvent) {
        receivedCounter.increment();

        // 1. Single Instant.now() authoritative nanosecond calculation
        Instant receivedAt = Instant.now();
        long timestampNanos = receivedAt.getEpochSecond() * 1_000_000_000L + receivedAt.getNano();

        // 2. Server-side validation and sanitization
        FrontendLogEvent sanitized = FrontendLogSanitizer.sanitize(rawEvent);
        if (sanitized == null) {
            return;
        }

        // Build log line JSON containing clientEventTimestamp and sanitized fields
        Map<String, Object> logLineMap = new HashMap<>();
        logLineMap.put("timestamp", receivedAt.toString());
        if (sanitized.getTimestamp() != null) {
            logLineMap.put("clientEventTimestamp", sanitized.getTimestamp());
        }
        logLineMap.put("serviceName", sanitized.getServiceName());
        logLineMap.put("level", sanitized.getLevel());
        logLineMap.put("loggerName", sanitized.getLoggerName());
        logLineMap.put("message", sanitized.getMessage());
        if (sanitized.getCorrelationId() != null) logLineMap.put("correlationId", sanitized.getCorrelationId());
        if (sanitized.getErrorType() != null) logLineMap.put("errorType", sanitized.getErrorType());
        if (sanitized.getHttpStatus() != null) logLineMap.put("httpStatus", sanitized.getHttpStatus());
        if (sanitized.getHttpMethod() != null) logLineMap.put("httpMethod", sanitized.getHttpMethod());
        if (sanitized.getApiEndpoint() != null) logLineMap.put("apiEndpoint", sanitized.getApiEndpoint());
        if (sanitized.getPageUrl() != null) logLineMap.put("pageUrl", sanitized.getPageUrl());
        if (sanitized.getExecutionDurationMs() != null) logLineMap.put("executionDurationMs", sanitized.getExecutionDurationMs());
        if (sanitized.getStackTrace() != null) logLineMap.put("stackTrace", sanitized.getStackTrace());
        if (sanitized.getComponentStack() != null) logLineMap.put("componentStack", sanitized.getComponentStack());
        if (sanitized.getBrowserInfo() != null) logLineMap.put("browserInfo", sanitized.getBrowserInfo());
        if (sanitized.getClientReportedTenantId() != null) logLineMap.put("clientReportedTenantId", sanitized.getClientReportedTenantId());
        if (sanitized.getClientReportedUserId() != null) logLineMap.put("clientReportedUserId", sanitized.getClientReportedUserId());

        // 3. Dispatch to bounded async executor
        executor.execute(() -> {
            try {
                String serializedEvent = objectMapper.writeValueAsString(logLineMap);

                // Build Loki Push envelope
                Map<String, Object> streamLabels = Map.of(
                        "serviceName", sanitized.getServiceName(),
                        "level", sanitized.getLevel()
                );

                List<Object> valueEntry = List.of(String.valueOf(timestampNanos), serializedEvent);

                Map<String, Object> streamEntry = Map.of(
                        "stream", streamLabels,
                        "values", List.of(valueEntry)
                );

                Map<String, Object> lokiEnvelope = Map.of("streams", List.of(streamEntry));
                String envelopeJson = objectMapper.writeValueAsString(lokiEnvelope);

                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(alloyPushUrl))
                        .timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(envelopeJson))
                        .build();

                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    forwardedCounter.increment();
                } else {
                    failedCounter.increment();
                    logThrottledWarning("Alloy returned non-2xx status: " + response.statusCode());
                }
            } catch (Exception e) {
                failedCounter.increment();
                logThrottledWarning("Failed to forward frontend log to Alloy at " + alloyPushUrl + ": " + e.getMessage());
            }
        });
    }

    private void logThrottledWarning(String message) {
        long now = System.currentTimeMillis();
        long prev = lastErrorLogTime.get();
        // Throttle log output to at most once per 10 seconds
        if (now - prev > 10_000 && lastErrorLogTime.compareAndSet(prev, now)) {
            log.warn("[ForwarderLogger] {}", message);
        }
    }
}

