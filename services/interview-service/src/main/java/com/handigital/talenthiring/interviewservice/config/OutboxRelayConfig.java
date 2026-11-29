package com.handigital.talenthiring.interviewservice.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Relay configuration. Scheduling is switched on only when
 * interview.outbox.relay.enabled=true (the default); without it the relay bean
 * still exists and can be driven directly, which is what the tests do.
 */
@Configuration
@EnableConfigurationProperties(OutboxRelayProperties.class)
public class OutboxRelayConfig {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "interview.outbox.relay.enabled", havingValue = "true")
    @EnableScheduling
    static class SchedulingEnabled {
    }
}
