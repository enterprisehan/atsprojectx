package com.handigital.talenthiring.applicationservice.config;

import com.handigital.talenthiring.applicationservice.service.ApplicationResumeUploadRelay;
import com.handigital.talenthiring.applicationservice.service.ResumeUploadRelayScheduler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * F10 on the producer side: the resume upload relay is OFF by default; when
 * switched on, startup fails in EVERY profile unless the service-token
 * signing key is explicitly configured (never the bundled development key)
 * and document-service's URL is valid. Messages never echo values.
 */
class ResumeUploadRelayStartupCheckTest {

    private static final String CANARY_KEY = "-----BEGIN PRIVATE KEY-----\nQ0FOQVJZLUtFWQ==\n-----END PRIVATE KEY-----";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> context.getBeanFactory()
                    .setConversionService(ApplicationConversionService.getSharedInstance()))
            .withUserConfiguration(ResumeUploadRelayConfig.class)
            .withBean(ApplicationResumeUploadRelay.class, () -> mock(ApplicationResumeUploadRelay.class))
            .withPropertyValues(
                    "application.resume-upload.relay.interval=5s",
                    "application.resume-upload.relay.batch-size=5",
                    "application.resume-upload.relay.claim-timeout=3m",
                    "application.resume-upload.relay.max-attempts=28",
                    "application.resume-upload.relay.backoff=5s,30s",
                    "application.resume-upload.relay.max-pending-age=3d",
                    "application.resume-upload.relay.delivered-retention=30d");

    @Test
    void applicationYaml_defaultsTheRelayToOff() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yaml"));
        assertThat(yaml.getObject().getProperty("application.resume-upload.relay.enabled"))
                .isEqualTo("${RESUME_UPLOAD_RELAY_ENABLED:false}");
    }

    @Test
    void disabled_createsNoSchedulerAndChecksNothing() {
        runner.withPropertyValues("document-service.base-url=http://document-service:8085")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(ResumeUploadRelayScheduler.class);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "dev", "local", "test", "prod", "production"})
    void enabledWithoutAnExplicitSigningKey_failsInEveryProfile(String profile) {
        runner.withPropertyValues("application.resume-upload.relay.enabled=true",
                        "document-service.base-url=http://document-service:8085",
                        "spring.profiles.active=" + profile)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause()
                        .hasMessageContaining("requires APPLICATION_SERVICE_TOKEN_PRIVATE_KEY"));
    }

    @Test
    void enabledWithAnInvalidDocumentServiceUrl_fails_withoutEchoingTheKey() {
        for (String url : new String[]{"", "not a url", "ftp://document-service", "document-service:8085"}) {
            runner.withPropertyValues("application.resume-upload.relay.enabled=true",
                            "application-service.service-token.private-key=" + CANARY_KEY,
                            "document-service.base-url=" + url)
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("DOCUMENT_SERVICE_URL");
                        assertThat(context.getStartupFailure().toString()).doesNotContain("Q0FOQVJZLUtFWQ");
                    });
        }
    }

    @Test
    void enabledAndConfigured_startsTheScheduler() {
        runner.withPropertyValues("application.resume-upload.relay.enabled=true",
                        "application-service.service-token.private-key=/run/secrets/talent-hiring/key.pem",
                        "document-service.base-url=http://document-service:8085")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ResumeUploadRelayScheduler.class);
                });
    }
}
