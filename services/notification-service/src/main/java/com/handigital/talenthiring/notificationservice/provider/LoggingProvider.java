package com.handigital.talenthiring.notificationservice.provider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The only provider in Phase 11B: "delivers" by writing one log line and
 * always succeeds. It sends nothing and opens no connection.
 *
 * The log line carries identifiers only — notification ID, type, recipient
 * type and ID. Never the email address, the recipient's name, any variable
 * value or anything token-like.
 */
public class LoggingProvider implements ChannelProvider {

    public static final String NAME = "logging";

    private static final Logger log = LoggerFactory.getLogger(LoggingProvider.class);

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public ProviderResult deliver(DeliveryRequest request) {
        log.info("Notification {} delivered by provider={}: type={} recipientType={} recipientId={} result=SUCCESS",
                request.notificationId(), NAME, request.notificationType(),
                request.recipientType(), request.recipientId());
        return ProviderResult.success(NAME, NAME + "-" + request.notificationId());
    }
}
