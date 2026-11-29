package com.handigital.talenthiring.notificationservice.provider;

import com.handigital.talenthiring.notificationservice.controller.NotificationController;
import com.handigital.talenthiring.notificationservice.entity.Notification;
import com.handigital.talenthiring.notificationservice.service.NotificationIntakeService;
import jakarta.persistence.Entity;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The provider seam stays independent of transport, authentication and
 * persistence, and intake never reaches it.
 */
class ProviderIsolationTest {

    private static final Path PROVIDER_SOURCES =
            Path.of("src/main/java/com/handigital/talenthiring/notificationservice/provider");

    /** Imports that would mean networking, mail, HTTP, security or persistence inside the provider layer. */
    private static final List<String> FORBIDDEN_IMPORTS = List.of(
            "java.net", "java.nio.channels", "javax.net", "jakarta.mail", "org.springframework.mail",
            "org.springframework.web", "org.springframework.http", "org.springframework.security",
            "jakarta.servlet", "jakarta.persistence", "org.springframework.jdbc", "org.springframework.data",
            "io.jsonwebtoken", "kafka", "ServicePrincipal", "entity.Notification;", "repository.");

    @Test
    void providerSources_importNoNetworkMailSecurityOrPersistenceTypes() throws IOException {
        List<Path> sources;
        try (Stream<Path> files = Files.list(PROVIDER_SOURCES)) {
            sources = files.filter(file -> file.toString().endsWith(".java")).toList();
        }
        assertEquals(4, sources.size(), sources.toString());

        for (Path source : sources) {
            List<String> imports = Files.readAllLines(source).stream()
                    .filter(line -> line.startsWith("import "))
                    .toList();
            for (String line : imports) {
                for (String forbidden : FORBIDDEN_IMPORTS) {
                    assertFalse(line.contains(forbidden), source.getFileName() + ": " + line);
                }
            }
        }
    }

    @Test
    void loggingProvider_isStateless_holdingNoClientOrConnection() {
        assertTrue(Arrays.stream(LoggingProvider.class.getDeclaredFields())
                .allMatch(field -> Modifier.isStatic(field.getModifiers())));
        Constructor<?>[] constructors = LoggingProvider.class.getConstructors();
        assertEquals(1, constructors.length);
        assertEquals(0, constructors[0].getParameterCount());
    }

    @Test
    void providerReceivesAProviderNeutralRequest_neverTheEntity() throws NoSuchMethodException {
        Method deliver = ChannelProvider.class.getMethod("deliver", DeliveryRequest.class);
        assertEquals(ProviderResult.class, deliver.getReturnType());
        assertEquals(2, ChannelProvider.class.getMethods().length);

        assertFalse(DeliveryRequest.class.isAnnotationPresent(Entity.class));
        for (RecordComponent component : DeliveryRequest.class.getRecordComponents()) {
            Class<?> type = component.getType();
            assertFalse(type.isAnnotationPresent(Entity.class), component.getName());
            assertFalse(type == Notification.class, component.getName());
            assertFalse(type.getName().startsWith("jakarta."), component.getName());
            assertFalse(type.getName().startsWith("org.springframework."), component.getName());
        }
        assertEquals(List.of("notificationId", "notificationType", "recipientType", "recipientId",
                        "recipientEmail", "recipientName", "templateVersion", "variables", "content"),
                Arrays.stream(DeliveryRequest.class.getRecordComponents()).map(RecordComponent::getName).toList());
    }

    @Test
    void intakeNeverDependsOnAChannelProvider() {
        for (Class<?> intake : List.of(NotificationController.class, NotificationIntakeService.class)) {
            for (Field field : intake.getDeclaredFields()) {
                assertFalse(ChannelProvider.class.isAssignableFrom(field.getType()), intake.getSimpleName());
            }
            for (Constructor<?> constructor : intake.getConstructors()) {
                for (Class<?> parameter : constructor.getParameterTypes()) {
                    assertFalse(ChannelProvider.class.isAssignableFrom(parameter), intake.getSimpleName());
                }
            }
        }
    }
}
