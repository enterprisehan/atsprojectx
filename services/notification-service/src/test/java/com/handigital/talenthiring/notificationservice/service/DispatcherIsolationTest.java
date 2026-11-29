package com.handigital.talenthiring.notificationservice.service;

import com.handigital.talenthiring.notificationservice.controller.NotificationController;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Intake and delivery stay apart: intake never reaches the dispatcher, and the
 * dispatcher is plain, explicitly invoked logic — no endpoint, no scheduler,
 * no async execution.
 */
class DispatcherIsolationTest {

    @Test
    void intakeNeverDependsOnTheDispatcher() {
        for (Class<?> intake : List.of(NotificationController.class, NotificationIntakeService.class)) {
            for (Field field : intake.getDeclaredFields()) {
                assertFalse(NotificationDispatcher.class.isAssignableFrom(field.getType()), intake.getSimpleName());
            }
            for (Constructor<?> constructor : intake.getConstructors()) {
                assertFalse(Arrays.asList(constructor.getParameterTypes()).contains(NotificationDispatcher.class),
                        intake.getSimpleName());
            }
        }
    }

    @Test
    void dispatcherHasNoEndpointSchedulerOrAsyncMethod() {
        List<Class<? extends Annotation>> forbidden = List.of(Scheduled.class, Async.class, RequestMapping.class);
        for (Class<? extends Annotation> annotation : forbidden) {
            assertFalse(NotificationDispatcher.class.isAnnotationPresent(annotation), annotation.getSimpleName());
        }
        for (Method method : NotificationDispatcher.class.getDeclaredMethods()) {
            for (Annotation annotation : method.getAnnotations()) {
                assertFalse(annotation.annotationType().getPackageName().startsWith("org.springframework.scheduling"),
                        method.getName());
                assertFalse(annotation.annotationType().getPackageName().startsWith("org.springframework.web"),
                        method.getName());
            }
        }
    }
}
