package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.config.ProvisioningRelayProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

import java.time.OffsetDateTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Runs CandidateAccountProvisioningRelay on its own daemon thread, on a fixed
 * delay (the producer-relay pattern used across services; not @Scheduled).
 * Created only when application.account-provisioning.relay.enabled=true.
 * Pending events survive restarts — they are rows, not in-memory tasks — and
 * the first run after startup picks them up.
 */
public class ProvisioningRelayScheduler implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ProvisioningRelayScheduler.class);

    private final CandidateAccountProvisioningRelay relay;
    private final ProvisioningRelayProperties properties;
    private ScheduledExecutorService executor;

    public ProvisioningRelayScheduler(CandidateAccountProvisioningRelay relay, ProvisioningRelayProperties properties) {
        this.relay = relay;
        this.properties = properties;
    }

    @Override
    public synchronized void start() {
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "candidate-account-provisioning-relay");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::runSafely, properties.initialDelay().toMillis(),
                properties.interval().toMillis(), TimeUnit.MILLISECONDS);
    }

    private void runSafely() {
        try {
            relay.runOnce(OffsetDateTime.now());
        } catch (RuntimeException exception) {
            // Keep the schedule alive; everything still due is retried next run.
            log.error("Candidate account provisioning relay run failed: {}", exception.getClass().getSimpleName(), exception);
        }
    }

    @Override
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdown();
            executor = null;
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return executor != null;
    }
}
