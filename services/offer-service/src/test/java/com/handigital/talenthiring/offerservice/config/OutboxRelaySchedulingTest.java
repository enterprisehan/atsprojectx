package com.handigital.talenthiring.offerservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.config.ScheduledTaskHolder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * offer.outbox.relay.enabled switches scheduling on and off. A minimal
 * context (no database, no TestDatabaseIsolation) proves the switch itself;
 * the relay's behaviour is OfferOutcomeRelayIntegrationTest.
 */
class OutboxRelaySchedulingTest {

    @Configuration
    static class ScheduledProbe {
        @Bean
        Probe probe() {
            return new Probe();
        }
    }

    static class Probe {
        @Scheduled(fixedDelayString = "${offer.outbox.relay.interval}")
        void run() {
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(OutboxRelayConfig.class, ScheduledProbe.class)
            .withPropertyValues(
                    "offer.outbox.relay.interval=5s",
                    "offer.outbox.relay.initial-delay=10s",
                    "offer.outbox.relay.batch-size=20",
                    "offer.outbox.relay.claim-timeout=2m",
                    "offer.outbox.relay.max-attempts=28",
                    "offer.outbox.relay.backoff=5s,30s,2m,10m,1h");

    @Test
    void enabled_registersTheScheduledRelayTask() {
        runner.withPropertyValues("offer.outbox.relay.enabled=true").run(context -> {
            assertThat(context).hasSingleBean(ScheduledTaskHolder.class);
            assertThat(context.getBean(ScheduledTaskHolder.class).getScheduledTasks()).hasSize(1);
            OutboxRelayProperties properties = context.getBean(OutboxRelayProperties.class);
            assertThat(properties.backoff()).hasSize(5);
            assertThat(properties.maxAttempts()).isEqualTo(28);
        });
    }

    @Test
    void disabled_schedulesNothing() {
        runner.withPropertyValues("offer.outbox.relay.enabled=false").run(context ->
                assertThat(context).doesNotHaveBean(ScheduledTaskHolder.class));
    }
}
