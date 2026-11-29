package com.handigital.talenthiring.offerservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * offer.outbox.relay.rate-card-events-enabled, the Batch 3 rollback switch:
 * how it binds and what it defaults to. A minimal context, as in
 * OutboxRelaySchedulingTest; the relay behaviour with the switch off is
 * RateCardRelaySwitchIntegrationTest.
 */
class OutboxRelayRateCardSwitchTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(OutboxRelayConfig.class)
            .withPropertyValues(
                    "offer.outbox.relay.enabled=false",
                    "offer.outbox.relay.interval=5s",
                    "offer.outbox.relay.initial-delay=10s",
                    "offer.outbox.relay.batch-size=20",
                    "offer.outbox.relay.claim-timeout=2m",
                    "offer.outbox.relay.max-attempts=28",
                    "offer.outbox.relay.backoff=5s,30s,2m,10m,1h");

    @Test
    void unset_meansOn() {
        runner.run(context ->
                assertThat(context.getBean(OutboxRelayProperties.class).rateCardEventsEnabled()).isTrue());
    }

    @Test
    void false_bindsOff() {
        runner.withPropertyValues("offer.outbox.relay.rate-card-events-enabled=false").run(context ->
                assertThat(context.getBean(OutboxRelayProperties.class).rateCardEventsEnabled()).isFalse());
    }

    @Test
    void true_bindsOn() {
        runner.withPropertyValues("offer.outbox.relay.rate-card-events-enabled=true").run(context ->
                assertThat(context.getBean(OutboxRelayProperties.class).rateCardEventsEnabled()).isTrue());
    }

    @Test
    void theRecordItself_defaultsANullToOn_andKeepsAnExplicitFalse() {
        List<Duration> backoff = List.of(Duration.ofSeconds(5));
        assertThat(new OutboxRelayProperties(false, Duration.ofSeconds(5), null, 20, Duration.ofMinutes(2), 28,
                backoff, null).rateCardEventsEnabled()).isTrue();
        assertThat(new OutboxRelayProperties(false, Duration.ofSeconds(5), null, 20, Duration.ofMinutes(2), 28,
                backoff, false).rateCardEventsEnabled()).isFalse();
    }
}
