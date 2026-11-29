package com.handigital.talenthiring.notificationservice.template;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The template layer is pure text processing: no network, mail, HTTP,
 * persistence, security, expression engine, scripting or reflection.
 */
class TemplateIsolationTest {

    private static final Path TEMPLATE_SOURCES =
            Path.of("src/main/java/com/handigital/talenthiring/notificationservice/template");

    private static final List<String> FORBIDDEN_IMPORTS = List.of(
            "java.net", "javax.net", "java.nio.channels", "jakarta.mail", "org.springframework.mail",
            "org.springframework.web", "org.springframework.http", "org.springframework.security",
            "org.springframework.expression", "javax.script", "java.lang.reflect", "jakarta.servlet",
            "jakarta.persistence", "org.springframework.jdbc", "org.springframework.data", "io.jsonwebtoken",
            "provider.", "repository.", "entity.", "kafka", "thymeleaf", "freemarker", "mustache", "velocity");

    @Test
    void templateSources_importNothingExecutableOrNetworked() throws IOException {
        List<Path> sources;
        try (Stream<Path> files = Files.list(TEMPLATE_SOURCES)) {
            sources = files.filter(file -> file.toString().endsWith(".java")).toList();
        }
        assertTrue(sources.size() >= 8, sources.toString());

        for (Path source : sources) {
            for (String line : Files.readAllLines(source)) {
                if (!line.startsWith("import ")) {
                    continue;
                }
                for (String forbidden : FORBIDDEN_IMPORTS) {
                    assertFalse(line.contains(forbidden), source.getFileName() + ": " + line);
                }
            }
        }
    }
}
