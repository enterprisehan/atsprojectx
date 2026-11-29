package com.handigital.talenthiring.documentservice.scanner;

import com.handigital.talenthiring.documentservice.exception.ScanUnavailableException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Streams a file to clamd with the INSTREAM command (zINSTREAM\0, then
 * length-prefixed chunks, then a zero-length chunk) and reads one
 * NUL-terminated reply:
 *
 *   "stream: OK"            -> clean
 *   "stream: <name> FOUND"  -> infected (name sanitized)
 *   anything else           -> ScanUnavailableException (fail closed): an
 *                              "... ERROR" reply (size limit, no database),
 *                              a malformed or oversized reply, a timeout, a
 *                              refused or dropped connection.
 *
 * Bounded: connect timeout, a per-read timeout, and a total deadline checked
 * between chunks and while reading the reply. The content is never logged;
 * exception messages carry only fixed text.
 */
public class ClamAvScanner implements ResumeScanner {

    private static final byte[] INSTREAM = "zINSTREAM\0".getBytes(StandardCharsets.US_ASCII);
    private static final int MAX_REPLY_BYTES = 1024;
    private static final Pattern FOUND = Pattern.compile("^stream: (.+) FOUND$");
    private static final Pattern SAFE_SIGNATURE = Pattern.compile("[^A-Za-z0-9._:\\-]");

    private final ClamAvProperties properties;

    public ClamAvScanner(ClamAvProperties properties) {
        if (!properties.configured()) {
            throw new IllegalArgumentException("ClamAV host is required");
        }
        this.properties = properties;
    }

    @Override
    public Verdict scan(byte[] content) {
        long deadline = System.nanoTime() + properties.totalTimeout().toNanos();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(properties.host(), properties.port()),
                    millis(properties.connectTimeout()));
            socket.setSoTimeout(millis(properties.readTimeout()));
            OutputStream out = socket.getOutputStream();
            out.write(INSTREAM);
            for (int offset = 0; offset < content.length; offset += properties.chunkSize()) {
                checkDeadline(deadline);
                int length = Math.min(properties.chunkSize(), content.length - offset);
                out.write(lengthPrefix(length));
                out.write(content, offset, length);
            }
            out.write(lengthPrefix(0));
            out.flush();
            return interpret(readReply(socket.getInputStream(), deadline));
        } catch (ScanUnavailableException unavailable) {
            throw unavailable;
        } catch (SocketTimeoutException timeout) {
            throw new ScanUnavailableException("Malware scanner timed out");
        } catch (IOException | RuntimeException failure) {
            throw new ScanUnavailableException("Malware scanner unavailable: " + failure.getClass().getSimpleName());
        }
    }

    static Verdict interpret(String reply) {
        if ("stream: OK".equals(reply)) {
            return Verdict.clean();
        }
        var found = FOUND.matcher(reply);
        if (found.matches()) {
            String signature = SAFE_SIGNATURE.matcher(found.group(1)).replaceAll("");
            return Verdict.infected(signature.isEmpty() ? "UNKNOWN" : truncate(signature, 100));
        }
        // "INSTREAM size limit exceeded. ERROR", "... ERROR", or anything unexpected.
        throw new ScanUnavailableException("Malware scanner returned no verdict");
    }

    private static String readReply(InputStream in, long deadline) throws IOException {
        ByteArrayOutputStream reply = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == 0) {
                return reply.toString(StandardCharsets.US_ASCII).trim();
            }
            if (reply.size() >= MAX_REPLY_BYTES) {
                throw new ScanUnavailableException("Malware scanner reply too long");
            }
            reply.write(b);
            checkDeadline(deadline);
        }
        // Connection closed before the terminator.
        throw new ScanUnavailableException("Malware scanner closed the connection without a verdict");
    }

    private static void checkDeadline(long deadline) {
        if (System.nanoTime() - deadline > 0) {
            throw new ScanUnavailableException("Malware scan exceeded its total timeout");
        }
    }

    private static byte[] lengthPrefix(int length) {
        return new byte[]{(byte) (length >>> 24), (byte) (length >>> 16), (byte) (length >>> 8), (byte) length};
    }

    private static int millis(Duration duration) {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(1, duration.toMillis()));
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
