package com.handigital.talenthiring.authservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Stage A1: the DEV/TEST keypairs must never reach a deployable artifact. Everything
 * in target/classes goes into the jar, so it must contain no PEM file and no private-key
 * material; the keys exist on the test classpath only (pom.xml testResources).
 */
class PackagedKeyExclusionTest {

    private static final Path MAIN_OUTPUT = Path.of("target", "classes");

    @Test
    void theMainOutputThatBecomesTheJarHoldsNoKeyMaterial() throws IOException {
        assertThat(MAIN_OUTPUT.resolve("application.yaml")).as("run from the module directory after compile").exists();
        List<Path> files;
        try (Stream<Path> walk = Files.walk(MAIN_OUTPUT)) {
            files = walk.filter(Files::isRegularFile).toList();
        }
        assertThat(files).noneMatch(p -> p.getFileName().toString().matches("(?i).*\\.(pem|key|p12|pfx|jks|der)$"));
        assertThat(MAIN_OUTPUT.resolve("keys")).doesNotExist();
        for (Path file : files) {
            if (file.toString().endsWith(".class")) {
                continue;
            }
            String text = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
            assertThat(text).as(file.toString()).doesNotContain("PRIVATE KEY-----");
        }
    }

    @Test
    void theDevelopmentKeysAreOnTheTestClasspathOnly() throws IOException {
        for (String key : List.of("keys/private_key.pem", "keys/public_key.pem", "keys/auth_service_token_private_key.pem")) {
            ClassPathResource resource = new ClassPathResource(key);
            assertThat(resource.exists()).as(key).isTrue();
            assertThat(resource.getURL().toString()).as(key).contains("test-classes");
        }
    }
}
