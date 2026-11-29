package com.handigital.talenthiring.notificationservice.mapper;

import com.handigital.talenthiring.notificationservice.entity.Notification;
import com.handigital.talenthiring.notificationservice.provider.DeliveryRequest;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

/**
 * Builds the provider-neutral DeliveryRequest from a stored notification, so
 * no provider ever sees the entity. Deliberately left out: the tenant, the
 * source service and event, the fingerprint and the secure-link references
 * (links are resolved to real links in a later phase). Variables are parsed
 * from their JSON column into a fresh map; DeliveryRequest copies it again.
 * Rendered content stays null until the template phase.
 */
@Component
public class DeliveryRequestMapper {

    private final JsonMapper jsonMapper;

    public DeliveryRequestMapper(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    @SuppressWarnings("unchecked")
    public DeliveryRequest toDeliveryRequest(Notification notification) {
        Map<String, Object> variables = jsonMapper.readValue(notification.getVariables(), Map.class);
        return new DeliveryRequest(
                notification.getId(),
                notification.getNotificationType(),
                notification.getRecipientType(),
                notification.getRecipientId(),
                notification.getRecipientEmail(),
                notification.getRecipientName(),
                notification.getTemplateVersion(),
                variables,
                // No template engine yet (Step 9): content is not rendered here.
                null);
    }
}
