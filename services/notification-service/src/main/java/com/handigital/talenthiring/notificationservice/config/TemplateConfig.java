package com.handigital.talenthiring.notificationservice.config;

import com.handigital.talenthiring.notificationservice.template.ClasspathTemplateCatalog;
import com.handigital.talenthiring.notificationservice.template.TemplateCatalog;
import com.handigital.talenthiring.notificationservice.template.TemplateRenderer;
import com.handigital.talenthiring.notificationservice.template.TemplateResolver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The template foundation (Step 9A). Nothing calls it yet: the dispatcher
 * starts rendering in a later step, so DeliveryRequest.content stays null.
 * Production ships no templates; any packaged template is validated at
 * startup, and an invalid one fails startup.
 */
@Configuration
public class TemplateConfig {

    @Bean
    public TemplateCatalog templateCatalog(
            @Value("${notification.templates.location:classpath*:notification-templates/**/*.json}") String location) {
        return new ClasspathTemplateCatalog(location);
    }

    @Bean
    public TemplateResolver templateResolver(TemplateCatalog templateCatalog,
                                             @Value("${notification.templates.default-locale:en}") String defaultLocale) {
        return new TemplateResolver(templateCatalog, defaultLocale);
    }

    @Bean
    public TemplateRenderer templateRenderer() {
        return new TemplateRenderer();
    }
}
