package com.handigital.talenthiring.documentservice.scanner;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * document.malware-scan.clamav.* — the clamd daemon the internal resume
 * upload streams files to (INSTREAM over TCP). No host means no scanner: the
 * upload then fails closed, and with the upload enabled startup fails.
 *
 * @param host           clamd host (CLAMAV_HOST); blank = not configured
 * @param port           clamd TCP port (3310)
 * @param connectTimeout TCP connect timeout
 * @param readTimeout    longest wait for any single read from clamd
 * @param totalTimeout   upper bound for one whole scan, connect to verdict
 * @param chunkSize      INSTREAM chunk size; clamd's StreamMaxLength must exceed 10 MB
 */
@ConfigurationProperties("document.malware-scan.clamav")
public record ClamAvProperties(
        String host,
        int port,
        Duration connectTimeout,
        Duration readTimeout,
        Duration totalTimeout,
        int chunkSize
) {

    private static final String PREFIX = "document.malware-scan.clamav.";

    public ClamAvProperties {
        host = host == null ? "" : host.trim();
        port = port == 0 ? 3310 : port;
        connectTimeout = positive(connectTimeout, Duration.ofSeconds(2), "connect-timeout");
        readTimeout = positive(readTimeout, Duration.ofSeconds(30), "read-timeout");
        totalTimeout = positive(totalTimeout, Duration.ofSeconds(45), "total-timeout");
        chunkSize = chunkSize == 0 ? 64 * 1024 : chunkSize;
        if (port < 1 || port > 65535) {
            throw new IllegalStateException(PREFIX + "port must be 1-65535");
        }
        if (chunkSize < 1024 || chunkSize > 1024 * 1024) {
            throw new IllegalStateException(PREFIX + "chunk-size must be 1 KiB - 1 MiB");
        }
        if (totalTimeout.compareTo(readTimeout) < 0) {
            throw new IllegalStateException(PREFIX + "total-timeout must be at least read-timeout");
        }
    }

    public boolean configured() {
        return !host.isEmpty();
    }

    private static Duration positive(Duration value, Duration fallback, String name) {
        Duration resolved = value == null ? fallback : value;
        if (resolved.isNegative() || resolved.isZero()) {
            throw new IllegalStateException(PREFIX + name + " must be positive");
        }
        return resolved;
    }
}
