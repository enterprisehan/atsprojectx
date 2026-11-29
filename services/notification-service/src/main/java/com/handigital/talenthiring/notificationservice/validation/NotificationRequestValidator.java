package com.handigital.talenthiring.notificationservice.validation;

import com.handigital.talenthiring.notificationservice.dto.NotificationIntakeRequest;
import com.handigital.talenthiring.notificationservice.dto.NotificationIntakeRequest.SecureLink;
import com.handigital.talenthiring.notificationservice.exception.InvalidNotificationRequestException;
import com.handigital.talenthiring.notificationservice.service.CanonicalJson;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * The semantic intake rules on top of the DTO's bean validation. Collects every
 * problem and throws one InvalidNotificationRequestException (400). Messages
 * name the offending field or key, never a submitted value.
 *
 * The variable and link rules exist so Notification Service can never become a
 * place where credentials or bearer URLs are persisted: links travel only as
 * opaque resolver references, and a variable whose key reads like a URL, link,
 * token, secret, JTI or password is refused outright.
 */
@Component
public class NotificationRequestValidator {

    static final Pattern NOTIFICATION_TYPE = Pattern.compile("[A-Z][A-Z0-9_]{0,99}");
    static final Pattern VARIABLE_KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,99}");
    static final Pattern LINK_NAME = Pattern.compile("[a-z][A-Za-z0-9]{0,63}");
    static final List<String> FORBIDDEN_KEY_SUFFIXES = List.of("url", "link", "token", "secret", "jti", "password");
    /** A compact JWT (or any three dot-separated base64url segments) inside a contracted variable value. */
    static final Pattern CONTRACT_JWT_LIKE = Pattern.compile("[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}");

    static final int MAX_VARIABLES = 50;
    static final int MAX_STRING_VALUE_LENGTH = 1000;
    /** Upper bound on the stored variables document, in UTF-8 bytes. */
    static final int MAX_VARIABLES_BYTES = 16 * 1024;

    private final NotificationTypeRegistry notificationTypes;

    public NotificationRequestValidator(NotificationTypeRegistry notificationTypes) {
        this.notificationTypes = notificationTypes;
    }

    /** The request's values in the form intake stores and fingerprints. */
    public record ValidatedRequest(
            OffsetDateTime occurredAt,
            Map<String, Object> variables,
            Map<String, Map<String, String>> secureLinks,
            String correlationId
    ) {
    }

    public ValidatedRequest validate(NotificationIntakeRequest request, String callerServiceName) {
        List<String> errors = new ArrayList<>();

        String type = request.notificationType();
        if (!NOTIFICATION_TYPE.matcher(type).matches() || !notificationTypes.isSupported(type)) {
            errors.add("notificationType is not a supported notification type");
        }

        Map<String, Object> variables = validateVariables(request.variables(), errors);
        Map<String, Map<String, String>> secureLinks = validateSecureLinks(request.secureLinks(), callerServiceName, errors);
        OffsetDateTime occurredAt = parseOccurredAt(request.occurredAt(), errors);
        validateProducerContract(request, callerServiceName, errors);

        if (!errors.isEmpty()) {
            throw new InvalidNotificationRequestException(errors);
        }
        String correlationId = request.correlationId() == null ? null : request.correlationId().trim();
        return new ValidatedRequest(occurredAt, variables, secureLinks, correlationId);
    }

    private static Map<String, Object> validateVariables(Map<String, Object> variables, List<String> errors) {
        if (variables.size() > MAX_VARIABLES) {
            errors.add("variables may contain at most " + MAX_VARIABLES + " keys");
            return Map.of();
        }
        Map<String, Object> accepted = new TreeMap<>();
        for (Map.Entry<String, Object> entry : variables.entrySet()) {
            String key = entry.getKey();
            if (!VARIABLE_KEY.matcher(key).matches()) {
                errors.add("variables key must start with a letter and contain only letters, digits or '_' "
                        + "(at most 100 characters)");
                continue;
            }
            if (hasForbiddenSuffix(key)) {
                errors.add("variables." + key + " is not allowed: links, URLs, tokens and secrets "
                        + "must never be sent as variables");
                continue;
            }
            Object value = entry.getValue();
            if (!isScalar(value)) {
                errors.add("variables." + key + " must be a string, number or boolean");
                continue;
            }
            if (value instanceof String text && text.length() > MAX_STRING_VALUE_LENGTH) {
                errors.add("variables." + key + " must be at most " + MAX_STRING_VALUE_LENGTH + " characters");
                continue;
            }
            accepted.put(key, value);
        }
        if (errors.isEmpty() && CanonicalJson.write(accepted).getBytes(StandardCharsets.UTF_8).length > MAX_VARIABLES_BYTES) {
            errors.add("variables must be at most " + MAX_VARIABLES_BYTES + " bytes in total");
        }
        return accepted;
    }

    private static Map<String, Map<String, String>> validateSecureLinks(
            Map<String, SecureLink> secureLinks, String callerServiceName, List<String> errors) {
        if (secureLinks == null || secureLinks.isEmpty()) {
            return null;
        }
        Map<String, Map<String, String>> accepted = new TreeMap<>();
        for (Map.Entry<String, SecureLink> entry : secureLinks.entrySet()) {
            String name = entry.getKey();
            if (!LINK_NAME.matcher(name).matches()) {
                errors.add("secureLinks name must start with a lowercase letter and contain only letters or digits "
                        + "(at most 64 characters)");
                continue;
            }
            SecureLink link = entry.getValue();
            if (!callerServiceName.equals(link.resolver())) {
                errors.add("secureLinks." + name + ".resolver must be the calling service");
                continue;
            }
            accepted.put(name, Map.of("resolver", link.resolver(), "linkRef", link.linkRef()));
        }
        return accepted;
    }

    /**
     * The type's producer contract (ProducerContracts): who may send it and,
     * where fixed, exactly which variables and secure links it carries.
     * Messages name keys only, never values.
     */
    private static void validateProducerContract(NotificationIntakeRequest request, String callerServiceName,
                                                 List<String> errors) {
        ProducerContracts.forType(request.notificationType()).ifPresent(contract -> {
            if (!contract.sourceService().equals(callerServiceName)) {
                errors.add("notificationType " + request.notificationType() + " may only be sent by "
                        + contract.sourceService());
                return;
            }
            if (contract.recipientType() != null && request.recipient() != null
                    && contract.recipientType() != request.recipient().type()) {
                errors.add("recipient.type must be " + contract.recipientType() + " for " + request.notificationType());
            }
            if (contract.requiredVariables() != null) {
                java.util.Set<String> supplied = request.variables() == null ? java.util.Set.of() : request.variables().keySet();
                if (!supplied.equals(contract.requiredVariables())) {
                    errors.add("variables must be exactly " + new java.util.TreeSet<>(contract.requiredVariables())
                            + " for " + request.notificationType());
                } else {
                    for (String key : contract.requiredVariables()) {
                        if (!(request.variables().get(key) instanceof String text) || text.isBlank()) {
                            errors.add("variables." + key + " must be a non-blank string");
                        } else if (!"confirmationUrl".equals(key) && (text.contains("://") || CONTRACT_JWT_LIKE.matcher(text).find())) {
                            // Display data only: a link or token can never ride along in a variable.
                            errors.add("variables." + key + " must not contain a URL or token");
                        }
                    }
                }
            }
            if (contract.requiredLinks() != null) {
                java.util.Set<String> supplied = request.secureLinks() == null ? java.util.Set.of() : request.secureLinks().keySet();
                if (!supplied.equals(contract.requiredLinks())) {
                    errors.add("secureLinks must be exactly " + new java.util.TreeSet<>(contract.requiredLinks())
                            + " for " + request.notificationType());
                }
            }
        });
    }

    private static OffsetDateTime parseOccurredAt(String occurredAt, List<String> errors) {
        try {
            // ISO_OFFSET_DATE_TIME requires the offset: no timezone is ever assumed.
            return OffsetDateTime.parse(occurredAt, DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        } catch (DateTimeParseException exception) {
            errors.add("occurredAt must be an ISO-8601 timestamp with an offset, e.g. 2026-10-07T09:15:30+05:30");
            return null;
        }
    }

    static boolean hasForbiddenSuffix(String key) {
        if ("confirmationUrl".equals(key)) {
            return false;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        return FORBIDDEN_KEY_SUFFIXES.stream().anyMatch(lower::endsWith);
    }

    private static boolean isScalar(Object value) {
        return value instanceof String
                || value instanceof Boolean
                || value instanceof Integer || value instanceof Long
                || value instanceof BigInteger || value instanceof BigDecimal
                || (value instanceof Double number && Double.isFinite(number));
    }
}
