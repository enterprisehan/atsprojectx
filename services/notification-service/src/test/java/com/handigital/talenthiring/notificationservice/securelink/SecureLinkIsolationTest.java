package com.handigital.talenthiring.notificationservice.securelink;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The secure-link layer is a contract, not a transport: no persistence, no
 * JWT signing or keys, no mail, no HTTP client, no messaging, no scheduling.
 * Notification Service never owns Offer's signing secrets.
 */
class SecureLinkIsolationTest {

    private static final Path SOURCES =
            Path.of("src/main/java/com/handigital/talenthiring/notificationservice/securelink");

    private static final List<String> FORBIDDEN_IMPORTS = List.of(
            "jakarta.persistence", "org.hibernate", "org.springframework.jdbc", "java.sql", "javax.sql",
            "org.springframework.data", "repository.", "entity.",
            "io.jsonwebtoken", "java.security", "javax.crypto", "Key;",
            "jakarta.mail", "org.springframework.mail", "provider.",
            "java.net.http", "java.net.URL;", "java.net.Socket", "java.net.HttpURLConnection",
            "org.springframework.web", "org.springframework.http", "RestTemplate", "WebClient", "RestClient",
            "kafka", "org.springframework.scheduling", "java.util.concurrent", "org.springframework.security");

    @Test
    void secureLinkSources_importNoPersistenceSigningMailHttpMessagingOrScheduling() throws IOException {
        List<Path> sources;
        try (Stream<Path> files = Files.list(SOURCES)) {
            sources = files.filter(file -> file.toString().endsWith(".java")).toList();
        }
        // 10 core sources + CandidateActivationUrlPolicy (Step 3). The Auth resolver, which
        // must use HTTP and signing, deliberately lives in the client package instead.
        assertEquals(11, sources.size(), sources.toString());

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

    @Test
    void onlySecureLinkServiceCanCreateAResolvedLink() {
        for (Constructor<?> constructor : ResolvedSecureLink.class.getDeclaredConstructors()) {
            int modifiers = constructor.getModifiers();
            assertFalse(Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers),
                    "ResolvedSecureLink must not be constructible outside its package");
        }
        assertTrue(Modifier.isFinal(ResolvedSecureLink.class.getModifiers()), "and must not be subclassable");
    }
}
