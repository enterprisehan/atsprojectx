package com.handigital.talenthiring.notificationservice.config;

import com.handigital.talenthiring.notificationservice.service.DispatchScheduler;
import com.handigital.talenthiring.notificationservice.service.NotificationDispatcher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * The opt-in background dispatcher (notification.dispatch.scheduler.enabled=true)
 * and the dispatcher's retry/claim-recovery settings (notification.dispatch.*),
 * which apply to every dispatch, scheduled or explicit.
 */
@Configuration
@EnableConfigurationProperties(DispatchRetryProperties.class)
public class DispatchSchedulerConfig {

    @Bean
    @ConditionalOnProperty(name = "notification.dispatch.scheduler.enabled", havingValue = "true")
    public DispatchScheduler dispatchScheduler(
            NotificationDispatcher dispatcher,
            @Value("${notification.dispatch.scheduler.interval:5s}") Duration interval,
            @Value("${notification.dispatch.scheduler.batch-size:20}") int batchSize) {
        return new DispatchScheduler(dispatcher, interval, batchSize);
    }
}
