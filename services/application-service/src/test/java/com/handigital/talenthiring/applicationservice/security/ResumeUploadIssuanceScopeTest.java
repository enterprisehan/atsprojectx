package com.handigital.talenthiring.applicationservice.security;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * F2: an upload token may be minted only by the relay's client, from an
 * application the relay reloaded from the database — and the client may be
 * used only by the relay. A new call site (a controller, a service taking
 * ids from a request) fails this test and must be reviewed.
 */
class ResumeUploadIssuanceScopeTest {

    private static final Path MAIN = Path.of("src", "main", "java");

    @Test
    void onlyTheUploadClientMintsResumeUploadTokens() {
        assertThat(filesCalling("issueDocumentApplicationResumeToken("))
                .containsExactlyInAnyOrder("ServiceTokenIssuer.java", "ApplicationResumeUploadClient.java");
    }

    @Test
    void onlyTheRelayUsesTheUploadClient() {
        assertThat(filesCalling("ApplicationResumeUploadClient"))
                .containsExactlyInAnyOrder("ApplicationResumeUploadClient.java", "ApplicationResumeUploadRelay.java");
    }

    @Test
    void theStaffDocumentClientHasNoResumeUploadPath() {
        assertThat(filesCalling("/internal/v1/applications/{applicationId}/resume"))
                .containsExactly("ApplicationResumeUploadClient.java");
    }

    private static List<String> filesCalling(String needle) {
        try (Stream<Path> files = Files.walk(MAIN)) {
            return files.filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> withoutComments(read(path)).contains(needle))
                    .map(path -> path.getFileName().toString())
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Code only: a mention in a comment or Javadoc is not a call site. */
    private static String withoutComments(String source) {
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }

    private static String read(Path path) {
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
