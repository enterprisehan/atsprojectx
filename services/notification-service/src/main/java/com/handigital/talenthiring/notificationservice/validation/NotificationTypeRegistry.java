package com.handigital.talenthiring.notificationservice.validation;

/**
 * The notification types intake accepts. Arbitrary strings are never
 * accepted: a type exists only once its producer contract is finalized.
 */
public interface NotificationTypeRegistry {

    boolean isSupported(String notificationType);
}
