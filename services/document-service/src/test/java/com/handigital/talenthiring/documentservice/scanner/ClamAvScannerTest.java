package com.handigital.talenthiring.documentservice.scanner;

import com.handigital.talenthiring.documentservice.exception.ScanUnavailableException;
import com.handigital.talenthiring.documentservice.testsupport.FakeClamd;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The INSTREAM client against a deterministic fake clamd: the exact bytes
 * arrive (across chunk boundaries); OK is clean; FOUND is infected with a
 * sanitized name; every other outcome — clamd's own ERROR, a malformed or
 * oversized reply, a dropped connection, a hang, a refused port — fails
 * closed with ScanUnavailableException within the configured bounds.
 */
class ClamAvScannerTest {

    private static final FakeClamd CLAMD = new FakeClamd();

    @AfterAll
    static void stop() {
        CLAMD.close();
    }

    @BeforeEach
    void reset() {
        CLAMD.reset();
    }

    private static ClamAvScanner scanner(int port, Duration readTimeout, Duration totalTimeout) {
        return new ClamAvScanner(new ClamAvProperties("127.0.0.1", port, Duration.ofSeconds(1),
                readTimeout, totalTimeout, 1024));
    }

    private static ClamAvScanner scanner() {
        return scanner(CLAMD.port(), Duration.ofSeconds(2), Duration.ofSeconds(5));
    }

    @Test
    void clean_andTheExactBytesArriveAcrossChunks() {
        byte[] content = new byte[10_000];
        new Random(7).nextBytes(content);

        assertThat(scanner().scan(content).infected()).isFalse();
        assertThat(CLAMD.lastReceived()).isEqualTo(content);
    }

    @Test
    void found_isInfected_withTheSignatureName() {
        CLAMD.mode(FakeClamd.Mode.INFECTED);

        ResumeScanner.Verdict verdict = scanner().scan(new byte[]{1, 2, 3});

        assertThat(verdict.infected()).isTrue();
        assertThat(verdict.signature()).isEqualTo("Test.Fake-Signature");
    }

    @Test
    void foundSignatureIsSanitized_beforeItCanReachALog() {
        CLAMD.mode(FakeClamd.Mode.INFECTED_ODD_NAME);

        assertThat(scanner().scan(new byte[]{1}).signature()).matches("[A-Za-z0-9._:\\-]+");
    }

    @ParameterizedTest
    @EnumSource(value = FakeClamd.Mode.class, names = {"ERROR", "MALFORMED", "LONG_REPLY", "DROP"})
    void anythingButADefiniteVerdict_failsClosed(FakeClamd.Mode mode) {
        CLAMD.mode(mode);

        assertThatThrownBy(() -> scanner().scan(new byte[]{1}))
                .isInstanceOf(ScanUnavailableException.class);
    }

    @Test
    void hangingScanner_failsClosedWithinTheReadTimeout() {
        CLAMD.mode(FakeClamd.Mode.HANG);
        long started = System.nanoTime();

        assertThatThrownBy(() -> scanner(CLAMD.port(), Duration.ofMillis(500), Duration.ofSeconds(2)).scan(new byte[]{1}))
                .isInstanceOf(ScanUnavailableException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void refusedConnection_failsClosed() {
        assertThatThrownBy(() -> scanner(9, Duration.ofSeconds(1), Duration.ofSeconds(2)).scan(new byte[]{1}))
                .isInstanceOf(ScanUnavailableException.class);
    }

    @Test
    void failureMessagesCarryNoContent() {
        CLAMD.mode(FakeClamd.Mode.MALFORMED);
        byte[] canary = "CONTENT-CANARY-123".getBytes();

        assertThatThrownBy(() -> scanner().scan(canary))
                .isInstanceOf(ScanUnavailableException.class)
                .message().doesNotContain("CONTENT-CANARY");
    }

    @Test
    void propertiesRejectNonsense_andDefaultTheRest() {
        ClamAvProperties defaults = new ClamAvProperties("clamav", 0, null, null, null, 0);
        assertThat(defaults.port()).isEqualTo(3310);
        assertThat(defaults.chunkSize()).isEqualTo(64 * 1024);
        assertThat(new ClamAvProperties(" ", 3310, null, null, null, 0).configured()).isFalse();
        assertThatThrownBy(() -> new ClamAvProperties("h", 70000, null, null, null, 0))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ClamAvProperties("h", 3310, null, Duration.ofSeconds(10), Duration.ofSeconds(5), 0))
                .isInstanceOf(IllegalStateException.class);
    }
}
