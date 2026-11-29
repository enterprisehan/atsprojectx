package com.handigital.talenthiring.notificationservice.service;

import com.handigital.talenthiring.notificationservice.service.NotificationDispatcher.DispatchResult;
import com.handigital.talenthiring.notificationservice.service.NotificationDispatcher.Outcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Drains claimable notifications through NotificationDispatcher on its own
 * daemon thread, on a fixed delay: each run dispatches up to {@code batchSize}
 * notifications, oldest first — QUEUED ones that are due (new, or a retry
 * whose next_attempt_at has passed) and PROCESSING ones whose claim expired.
 * Several instances are safe — the dispatcher's locking claim lets exactly one
 * win each notification — and one instance never overlaps itself (a single
 * thread, fixed delay).
 *
 * Opt-in (notification.dispatch.scheduler.enabled, default false), the same
 * own-thread pattern as the producers' relays rather than @Scheduled. Retries
 * are bounded by the dispatcher (notification.dispatch.max-attempts); a
 * re-queued notification is not due again until its backoff has passed, so a
 * run never spins on one failing notification.
 */
public class DispatchScheduler implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(DispatchScheduler.class);

    private final NotificationDispatcher dispatcher;
    private final Duration interval;
    private final int batchSize;
    private ScheduledExecutorService executor;

    public DispatchScheduler(NotificationDispatcher dispatcher, Duration interval, int batchSize) {
        if (interval == null || interval.isNegative() || interval.isZero()) {
            throw new IllegalStateException("notification.dispatch.scheduler.interval must be positive");
        }
        if (batchSize < 1) {
            throw new IllegalStateException("notification.dispatch.scheduler.batch-size must be at least 1");
        }
        this.dispatcher = dispatcher;
        this.interval = interval;
        this.batchSize = batchSize;
    }

    /** One drain: dispatches until nothing is QUEUED or the batch is used up. */
    public int runOnce() {
        int dispatched = 0;
        while (dispatched < batchSize) {
            DispatchResult result = dispatcher.dispatchNext();
            if (result.outcome() == Outcome.NOT_CLAIMED) {
                break;
            }
            dispatched++;
        }
        return dispatched;
    }

    @Override
    public synchronized void start() {
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "notification-dispatch");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::runSafely, interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void runSafely() {
        try {
            runOnce();
        } catch (RuntimeException exception) {
            // Keep the schedule alive; QUEUED rows stay queued, and a claim stranded by this
            // failure is recovered after the claim timeout.
            log.error("Notification dispatch run failed: {}", exception.getClass().getSimpleName(), exception);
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
