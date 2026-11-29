package com.handigital.talenthiring.notificationservice.testsupport;

import com.handigital.talenthiring.notificationservice.validation.NotificationTypeRegistry;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Test-only notification type registry. The production registry is
 * deliberately empty until a producer contract exists (Phase 11D), so intake
 * tests register one clearly artificial, infrastructure-only type here
 * instead of a fake business event in production code. Import explicitly.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestNotificationTypes {

    public static final String TEST_TYPE = "INTAKE_TEST";

    @Bean
    @Primary
    NotificationTypeRegistry testNotificationTypes() {
        return TEST_TYPE::equals;
    }
}
