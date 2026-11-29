package com.handigital.talenthiring.notificationservice.testsupport;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A minimal scripted SMTP server on 127.0.0.1 for tests — no external server,
 * no internet, no extra dependency. Speaks just enough ESMTP for Jakarta Mail:
 * EHLO/HELO, AUTH LOGIN/PLAIN (only when credentials are required), MAIL,
 * RCPT, DATA, RSET, NOOP, QUIT. It never offers STARTTLS.
 *
 * Replies to MAIL, RCPT and DATA are configurable, so tests can provoke 4xx and
 * 5xx refusals; "silent" mode accepts connections but never greets, to provoke
 * a read timeout. Every accepted message is kept as raw bytes.
 */
public final class FakeSmtpServer implements AutoCloseable {

    /** One accepted message. */
    public record Received(String mailFrom, List<String> rcptTo, byte[] raw) {

        public MimeMessage parse() {
            try {
                return new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw));
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        }

        public String rawText() {
            return new String(raw, StandardCharsets.ISO_8859_1);
        }
    }

    private final ServerSocket serverSocket;
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final List<Socket> open = new CopyOnWriteArrayList<>();
    private final AtomicInteger connections = new AtomicInteger();

    private volatile String mailFromReply;
    private volatile String rcptReply;
    private volatile String dataReply;
    private volatile String requiredUsername;
    private volatile String requiredPassword;
    private volatile boolean silent;

    public FakeSmtpServer() throws IOException {
        serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        reset();
        Thread acceptor = new Thread(this::acceptLoop, "fake-smtp-acceptor");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    /** Back to: accept everything, no AUTH, greet normally, nothing received. */
    public void reset() {
        mailFromReply = "250 OK";
        rcptReply = "250 OK";
        dataReply = "250 OK queued";
        requiredUsername = null;
        requiredPassword = null;
        silent = false;
        received.clear();
        connections.set(0);
    }

    public FakeSmtpServer mailFromReply(String reply) {
        this.mailFromReply = reply;
        return this;
    }

    public FakeSmtpServer rcptReply(String reply) {
        this.rcptReply = reply;
        return this;
    }

    public FakeSmtpServer dataReply(String reply) {
        this.dataReply = reply;
        return this;
    }

    public FakeSmtpServer requireAuth(String username, String password) {
        this.requiredUsername = username;
        this.requiredPassword = password;
        return this;
    }

    public FakeSmtpServer silent() {
        this.silent = true;
        return this;
    }

    public List<Received> received() {
        return List.copyOf(received);
    }

    public int connections() {
        return connections.get();
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        for (Socket socket : open) {
            socket.close();
        }
    }

    private void acceptLoop() {
        while (!serverSocket.isClosed()) {
            try {
                Socket socket = serverSocket.accept();
                connections.incrementAndGet();
                open.add(socket);
                Thread handler = new Thread(() -> handle(socket), "fake-smtp-session");
                handler.setDaemon(true);
                handler.start();
            } catch (IOException closed) {
                return;
            }
        }
    }

    private void handle(Socket socket) {
        try (socket) {
            if (silent) {
                // Never greet: the client's read timeout must fire.
                socket.getInputStream().read();
                return;
            }
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
            OutputStream out = socket.getOutputStream();
            send(out, "220 fake-smtp ESMTP ready");

            String mailFrom = null;
            List<String> rcptTo = new ArrayList<>();
            boolean authenticated = requiredUsername == null;
            String line;
            while ((line = in.readLine()) != null) {
                String upper = line.toUpperCase();
                if (upper.startsWith("EHLO")) {
                    send(out, "250-fake-smtp");
                    if (requiredUsername != null) {
                        send(out, "250-AUTH LOGIN PLAIN");
                    }
                    send(out, "250 OK");
                } else if (upper.startsWith("HELO")) {
                    send(out, "250 fake-smtp");
                } else if (upper.startsWith("AUTH LOGIN")) {
                    send(out, "334 VXNlcm5hbWU6");
                    String username = decode(in.readLine());
                    send(out, "334 UGFzc3dvcmQ6");
                    String password = decode(in.readLine());
                    authenticated = credentialsMatch(username, password);
                    send(out, authenticated ? "235 2.7.0 Authentication successful" : "535 5.7.8 Authentication failed");
                } else if (upper.startsWith("AUTH PLAIN")) {
                    String initial = line.length() > "AUTH PLAIN".length() ? line.substring("AUTH PLAIN".length()).trim() : "";
                    if (initial.isEmpty()) {
                        send(out, "334 ");
                        initial = in.readLine();
                    }
                    String[] parts = decode(initial).split("\0", -1);
                    authenticated = parts.length == 3 && credentialsMatch(parts[1], parts[2]);
                    send(out, authenticated ? "235 2.7.0 Authentication successful" : "535 5.7.8 Authentication failed");
                } else if (upper.startsWith("MAIL FROM:")) {
                    if (!authenticated) {
                        send(out, "530 5.7.0 Authentication required");
                        continue;
                    }
                    mailFrom = address(line);
                    rcptTo.clear();
                    send(out, mailFromReply);
                } else if (upper.startsWith("RCPT TO:")) {
                    if (rcptReply.startsWith("2")) {
                        rcptTo.add(address(line));
                    }
                    send(out, rcptReply);
                } else if (upper.equals("DATA")) {
                    send(out, "354 End data with <CR><LF>.<CR><LF>");
                    StringBuilder data = new StringBuilder();
                    String dataLine;
                    while ((dataLine = in.readLine()) != null && !dataLine.equals(".")) {
                        data.append(dataLine.startsWith("..") ? dataLine.substring(1) : dataLine).append("\r\n");
                    }
                    if (dataReply.startsWith("2")) {
                        received.add(new Received(mailFrom, List.copyOf(rcptTo),
                                data.toString().getBytes(StandardCharsets.ISO_8859_1)));
                    }
                    send(out, dataReply);
                } else if (upper.startsWith("RSET") || upper.startsWith("NOOP")) {
                    send(out, "250 OK");
                } else if (upper.startsWith("QUIT")) {
                    send(out, "221 Bye");
                    return;
                } else {
                    send(out, "502 5.5.2 Command not implemented");
                }
            }
        } catch (IOException ignored) {
            // Client went away.
        } finally {
            open.remove(socket);
        }
    }

    private boolean credentialsMatch(String username, String password) {
        return requiredUsername != null && requiredUsername.equals(username) && requiredPassword.equals(password);
    }

    private static String decode(String base64) {
        return base64 == null ? "" : new String(Base64.getDecoder().decode(base64.trim()), StandardCharsets.UTF_8);
    }

    private static String address(String command) {
        int open = command.indexOf('<');
        int close = command.indexOf('>');
        return open >= 0 && close > open ? command.substring(open + 1, close) : command.substring(command.indexOf(':') + 1).trim();
    }

    private static void send(OutputStream out, String line) throws IOException {
        out.write((line + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }
}
