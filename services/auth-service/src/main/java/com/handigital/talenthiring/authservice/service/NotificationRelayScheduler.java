package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.config.NotificationRelayProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

import java.time.OffsetDateTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Runs CandidateActivationNotificationRelay on its own single daemon thread,
 * on a fixed delay (offer-service's NotificationRelayScheduler pattern; not
 * @Scheduled). Created only when auth.notification-outbox.relay.enabled=true,
 * and idle (one warning) while notification-service.base-url is unset — rows
 * then simply stay PENDING; nothing is lost.
 */
public class NotificationRelayScheduler implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(NotificationRelayScheduler.class);

    private final CandidateActivationNotificationRelay relay;
    private final NotificationRelayProperties properties;
    private final boolean configured;
    private ScheduledExecutorService executor;

    public NotificationRelayScheduler(CandidateActivationNotificationRelay relay, NotificationRelayProperties properties,
                                      String notificationServiceBaseUrl) {
        this.relay = relay;
        this.properties = properties;
        this.configured = notificationServiceBaseUrl != null && !notificationServiceBaseUrl.isBlank();
    }

    @Override
    public synchronized void start() {
        if (!configured) {
            log.warn("Candidate activation relay idle: notification-service.base-url is not configured; "
                    + "activation notifications stay PENDING until it is.");
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "candidate-activation-relay");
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
            log.error("Candidate activation relay run failed: {}", exception.getClass().getSimpleName(), exception);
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
