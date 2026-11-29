package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.config.NotificationRelayProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

import java.time.OffsetDateTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Runs OfferNotificationRelay on its own single daemon thread, on a fixed
 * delay. Deliberately not @Scheduled/@EnableScheduling: enabling Spring
 * scheduling here would also start the offer-outcome relay regardless of its
 * own offer.outbox.relay.enabled switch. Each relay keeps its own switch.
 *
 * Created only when offer.notification-outbox.relay.enabled=true, and idle
 * (with one warning) while notification-service.base-url is not configured —
 * events then simply stay PENDING; nothing is lost.
 */
public class NotificationRelayScheduler implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(NotificationRelayScheduler.class);

    private final OfferNotificationRelay relay;
    private final NotificationRelayProperties properties;
    private final boolean configured;
    private ScheduledExecutorService executor;

    public NotificationRelayScheduler(OfferNotificationRelay relay, NotificationRelayProperties properties,
                                      String notificationServiceBaseUrl) {
        this.relay = relay;
        this.properties = properties;
        this.configured = notificationServiceBaseUrl != null && !notificationServiceBaseUrl.isBlank();
    }

    @Override
    public synchronized void start() {
        if (!configured) {
            log.warn("Offer notification relay idle: notification-service.base-url is not configured; "
                    + "notification events stay PENDING until it is.");
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "offer-notification-relay");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::runSafely, properties.initialDelay().toMillis(),
                properties.interval().toMillis(), TimeUnit.MILLISECONDS);
    }

    private void runSafely() {
        try {
            relay.runOnce(OffsetDateTime.now(OfferService.PROJECT_ZONE));
        } catch (RuntimeException exception) {
            // Keep the schedule alive; the next run retries everything still due.
            log.error("Offer notification relay run failed: {}", exception.getClass().getSimpleName(), exception);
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
