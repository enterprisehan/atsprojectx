package com.handigital.talenthiring.apigateway.logging;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/**
 * Dedicated bounded thread pool for telemetry forwarding to Grafana Alloy.
 * Configured with corePoolSize=2, maxPoolSize=8, queueCapacity=500.
 * Rejection handler increments gateway.frontend.logs.dropped_queue_full and discards task
 * without throwing RejectedExecutionException, ensuring callers are never blocked.
 */
@Configuration
public class FrontendLoggingConfiguration {

    @Bean(name = "frontendLogForwarderExecutor")
    public Executor frontendLogForwarderExecutor(MeterRegistry meterRegistry) {
        Counter droppedCounter = meterRegistry.counter("gateway.frontend.logs.dropped_queue_full");

        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(500);
        executor.setThreadNamePrefix("frontend-log-fwd-");
        executor.setRejectedExecutionHandler((runnable, exec) -> {
            droppedCounter.increment();
        });
        executor.initialize();
        return executor;
    }
}

