package com.handigital.talenthiring.notificationservice.testsupport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

/**
 * The stub-URL rule: only http://127.0.0.1:<port>, parsed rather than
 * prefix-matched. Identical in every service that has LoopbackUrls.
 */
class LoopbackUrlsTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1:12345",
            "http://127.0.0.1:12345/eureka/",
            "http://127.0.0.1:1",
            "http://127.0.0.1:65535/path?query=1",
            "HTTP://127.0.0.1:12345"
    })
    void acceptsLoopbackStubUrls(String url) {
        assertThat(LoopbackUrls.isLoopbackStubUrl(url)).isTrue();
        assertThatCode(() -> LoopbackUrls.requireLoopbackStubUrl("some.url", url)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // user-info: passes a "http://127.0.0.1:" prefix check, but the host is example.com
            "http://127.0.0.1:x@example.com/",
            "http://u@127.0.0.1:1/",
            "http://u:p@127.0.0.1:1/",
            // missing or invalid port
            "http://127.0.0.1/",
            "http://127.0.0.1:/",
            "http://127.0.0.1:0/",
            "http://127.0.0.1:70000/",
            "http://127.0.0.1:080/",
            // malformed, or not a server URL
            "http://127.0.0.1:80.example.com/",
            "not a url",
            "http://127.0.0.1:1 ",
            "http:127.0.0.1:1",
            "//127.0.0.1:1",
            // not exactly 127.0.0.1 (no names, no other spellings)
            "http://example.com:1",
            "http://localhost:1",
            "http://127.0.0.2:1",
            "http://127.0.0.1.nip.io:1",
            "http://0177.0.0.1:1",
            "http://[::1]:1",
            "http://[::ffff:127.0.0.1]:1",
            // other schemes
            "https://127.0.0.1:1",
            "ftp://127.0.0.1:1",
            // fragments
            "http://127.0.0.1:1/#fragment",
            "http://127.0.0.1:1#"
    })
    void rejectsEverythingElse(String url) {
        assertThat(LoopbackUrls.isLoopbackStubUrl(url)).isFalse();
        assertThatIllegalStateException().isThrownBy(() -> LoopbackUrls.requireLoopbackStubUrl("some.url", url));
    }

    @ParameterizedTest
    @NullAndEmptySource
    void rejectsMissingValues(String url) {
        assertThat(LoopbackUrls.isLoopbackStubUrl(url)).isFalse();
        assertThatIllegalStateException().isThrownBy(() -> LoopbackUrls.requireLoopbackStubUrl("some.url", url));
    }

    @Test
    void failureNamesThePropertyButNeverEchoesTheValue() {
        String withCredentials = "http://user:s3cret-value@example.com:1/";

        assertThatIllegalStateException()
                .isThrownBy(() -> LoopbackUrls.requireLoopbackStubUrl("downstream.base-url", withCredentials))
                .withMessageContaining("downstream.base-url")
                .withMessageNotContaining("s3cret-value")
                .withMessageNotContaining("example.com");
    }
}
