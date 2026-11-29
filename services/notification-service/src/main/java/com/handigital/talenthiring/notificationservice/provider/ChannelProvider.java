package com.handigital.talenthiring.notificationservice.provider;

/**
 * Delivers one notification through one channel (logging today; email, SMS
 * and others later). Implementations know nothing about HTTP requests,
 * authentication, persistence or tenants: they receive a provider-neutral
 * {@link DeliveryRequest} and answer with a {@link ProviderResult}.
 *
 * Not called by intake — the Phase 11C dispatcher is the only caller.
 * Implementations must not throw for a delivery problem; they report it as a
 * failure result.
 */
public interface ChannelProvider {

    /** The configuration name that selects this provider (notification.provider). */
    String name();

    ProviderResult deliver(DeliveryRequest request);
}
