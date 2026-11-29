package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.config.ResumeUploadRelayProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

import java.time.OffsetDateTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Runs ApplicationResumeUploadRelay on its own daemon thread, on a fixed
 * delay (ProvisioningRelayScheduler's pattern). Created only when
 * application.resume-upload.relay.enabled=true (RESUME_UPLOAD_RELAY_ENABLED,
 * default false): while off, queued rows wait — and expire — but nothing is
 * ever sent.
 */
public class ResumeUploadRelayScheduler implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ResumeUploadRelayScheduler.class);

    private final ApplicationResumeUploadRelay relay;
    private final ResumeUploadRelayProperties properties;
    private ScheduledExecutorService executor;

    public ResumeUploadRelayScheduler(ApplicationResumeUploadRelay relay, ResumeUploadRelayProperties properties) {
        this.relay = relay;
        this.properties = properties;
    }

    @Override
    public synchronized void start() {
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "resume-upload-relay");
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
            log.error("Resume upload relay run failed: {}", exception.getClass().getSimpleName());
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
