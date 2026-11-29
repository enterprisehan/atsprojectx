package com.handigital.talenthiring.auditservice.testsupport;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Validates that test context never touches non-test databases.
 */
public class TestIsolationGuard implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    static final String DATASOURCE_URL = "spring.datasource.url";
    static final String DATASOURCE_DRIVER = "spring.datasource.driver-class-name";

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        ConfigurableEnvironment environment = context.getEnvironment();
        context.addBeanFactoryPostProcessor((BeanFactoryPostProcessor) beanFactory -> check(environment));
    }

    static void check(ConfigurableEnvironment environment) {
        Binder binder = Binder.get(environment);
        String url = binder.bind(DATASOURCE_URL, String.class).orElse(null);
        if (url == null || url.isBlank() || !TestDatabaseIsolation.isIsolated(url)) {
            throw new IllegalStateException("Refusing to start a test context against a non-test database: "
                    + sanitizeUrl(url));
        }
    }

    public static String sanitizeUrl(String url) {
        if (url == null) return "null";
        int at = url.indexOf('@');
        if (at > 0) {
            int scheme = url.indexOf("://");
            return (scheme > 0 ? url.substring(0, scheme + 3) : "") + "redacted" + url.substring(at);
        }
        return url;
    }
}
