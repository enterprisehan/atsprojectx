package com.handigital.talenthiring.documentservice.scanner;

import com.handigital.talenthiring.documentservice.exception.ScanUnavailableException;
import com.handigital.talenthiring.documentservice.testsupport.ResumeSamples;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * OPT-IN: the INSTREAM client against a REAL clamd from the talent-hiring/clamav
 * image, on loopback only. Runs only when CLAMAV_IT_PORT is set (see the ClamAV
 * section of k8s/README.md); never in a normal build, and never against a
 * shared or production scanner.
 *
 * The EICAR anti-malware test file is assembled at runtime from reversed parts,
 * so this source contains no signature a local antivirus would quarantine.
 */
@EnabledIfEnvironmentVariable(named = "CLAMAV_IT_PORT", matches = "\\d{2,5}")
class ClamAvRealScannerTest {

    private static ClamAvScanner scanner() {
        return new ClamAvScanner(new ClamAvProperties("127.0.0.1", Integer.parseInt(System.getenv("CLAMAV_IT_PORT")),
                Duration.ofSeconds(2), Duration.ofSeconds(30), Duration.ofSeconds(45), 64 * 1024));
    }

    private static byte[] eicar() {
        String reversed = new StringBuilder("*H+H$!ELIF-TSET-SURIVITNA-DRADNATS")
                .append("-RACIE$}7)CC7)^P(45XZP\\4[PA@%P!O5X").reverse().toString();
        return reversed.getBytes(StandardCharsets.US_ASCII);
    }

    @Test
    void cleanPdf_isClean() {
        assertThat(scanner().scan(ResumeSamples.pdf("real-clamd")).infected()).isFalse();
    }

    @Test
    void cleanDocx_isClean() {
        assertThat(scanner().scan(ResumeSamples.docx()).infected()).isFalse();
    }

    @Test
    void eicar_isInfected() {
        ResumeScanner.Verdict verdict = scanner().scan(eicar());

        assertThat(verdict.infected()).isTrue();
        assertThat(verdict.signature()).containsIgnoringCase("Eicar");
    }

    @Test
    void eicarInsideAZip_isInfected() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("word/media/payload.bin"));
            zip.write(eicar());
            zip.closeEntry();
        }

        assertThat(scanner().scan(out.toByteArray()).infected()).isTrue();
    }

    @Test
    void tenMegabytes_isAccepted_andAboveStreamMaxLength_failsClosed() {
        byte[] tenMb = new byte[10 * 1024 * 1024];
        assertThat(scanner().scan(tenMb).infected()).isFalse();

        byte[] tooLarge = new byte[13 * 1024 * 1024];
        assertThatThrownBy(() -> scanner().scan(tooLarge)).isInstanceOf(ScanUnavailableException.class);
    }
}
