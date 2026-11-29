package com.handigital.talenthiring.documentservice.testsupport;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A loopback stand-in for clamd that speaks the real INSTREAM framing
 * (zINSTREAM\0, 4-byte big-endian length-prefixed chunks, a zero-length end
 * chunk, a NUL-terminated reply) and answers as told. Deterministic: no real
 * malware or signatures are involved. Records what it received.
 */
public final class FakeClamd implements AutoCloseable {

    public enum Mode { CLEAN, INFECTED, INFECTED_ODD_NAME, ERROR, MALFORMED, LONG_REPLY, DROP, HANG, BLOCK_THEN_CLEAN }

    private final ServerSocket server;
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread thread = new Thread(r, "fake-clamd");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicReference<Mode> mode = new AtomicReference<>(Mode.CLEAN);
    private final AtomicReference<byte[]> lastReceived = new AtomicReference<>();
    private final AtomicInteger scans = new AtomicInteger();
    private volatile CountDownLatch release = new CountDownLatch(0);
    private volatile CountDownLatch entered = new CountDownLatch(0);

    public FakeClamd() {
        try {
            server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        pool.submit(this::acceptLoop);
    }

    public int port() {
        return server.getLocalPort();
    }

    public void mode(Mode next) {
        mode.set(next);
    }

    public byte[] lastReceived() {
        return lastReceived.get();
    }

    public int scans() {
        return scans.get();
    }

    /** For BLOCK_THEN_CLEAN: the next scan waits inside the scanner until {@link #release()}. */
    public void armBlock() {
        release = new CountDownLatch(1);
        entered = new CountDownLatch(1);
    }

    public boolean awaitBlocked(long seconds) throws InterruptedException {
        return entered.await(seconds, TimeUnit.SECONDS);
    }

    public void release() {
        release.countDown();
    }

    public void reset() {
        mode.set(Mode.CLEAN);
        lastReceived.set(null);
        scans.set(0);
        release.countDown();
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                pool.submit(() -> handle(socket));
            } catch (IOException closed) {
                return;
            }
        }
    }

    private void handle(Socket socket) {
        try (socket) {
            DataInputStream in = new DataInputStream(socket.getInputStream());
            byte[] command = new byte[10];
            in.readFully(command);
            if (!Arrays.equals(command, "zINSTREAM\0".getBytes(StandardCharsets.US_ASCII))) {
                reply(socket.getOutputStream(), "UNKNOWN COMMAND");
                return;
            }
            ByteArrayOutputStream received = new ByteArrayOutputStream();
            int length;
            while ((length = in.readInt()) > 0) {
                byte[] chunk = new byte[length];
                in.readFully(chunk);
                received.write(chunk);
            }
            lastReceived.set(received.toByteArray());
            scans.incrementAndGet();

            OutputStream out = socket.getOutputStream();
            switch (mode.get()) {
                case CLEAN -> reply(out, "stream: OK");
                case INFECTED -> reply(out, "stream: Test.Fake-Signature FOUND");
                case INFECTED_ODD_NAME -> reply(out, "stream: Odd Name <script>;rm -rf FOUND");
                case ERROR -> reply(out, "INSTREAM size limit exceeded. ERROR");
                case MALFORMED -> reply(out, "what is this");
                case LONG_REPLY -> reply(out, "stream: " + "X".repeat(4096));
                case DROP -> { /* close without any reply */ }
                case HANG -> Thread.sleep(10_000);
                case BLOCK_THEN_CLEAN -> {
                    entered.countDown();
                    release.await(30, TimeUnit.SECONDS);
                    reply(out, "stream: OK");
                }
            }
        } catch (Exception ignored) {
            // the client gave up or the test ended
        }
    }

    private static void reply(OutputStream out, String text) throws IOException {
        out.write((text + "\0").getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    @Override
    public void close() {
        try {
            server.close();
        } catch (IOException ignored) {
            // closing anyway
        }
        pool.shutdownNow();
    }
}
