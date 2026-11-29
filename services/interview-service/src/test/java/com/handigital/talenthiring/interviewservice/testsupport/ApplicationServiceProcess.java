package com.handigital.talenthiring.interviewservice.testsupport;

import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

/**
 * A real application-service for the end-to-end tests: the built jar as a local
 * process on a loopback port, against its own throwaway Testcontainers PostgreSQL.
 * Everything else it calls points at the discard port. It can never reach a shared
 * database: the only URL it is given is the container's.
 */
public final class ApplicationServiceProcess {

    public static final String JAR_PROPERTY = "panel-outcome.e2e.application-jar";

    private final String jar = System.getProperty(JAR_PROPERTY);
    private final int port = freePort();
    private final PostgreSQLContainer database = new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"))
            .withDatabaseName("application_e2e_db");
    private final HttpClient http = HttpClient.newHttpClient();

    private Process process;
    private String runningKey;
    private boolean runningFlag;

    public String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    public PostgreSQLContainer database() {
        return database;
    }

    /** Starts it, or restarts it if the key or flag differs from what is running. */
    public synchronized void ensureRunning(String interviewServicePublicKey, boolean userActionsEnabled) throws Exception {
        if (process != null && process.isAlive() && interviewServicePublicKey.equals(runningKey)
                && userActionsEnabled == runningFlag) {
            return;
        }
        stop();
        if (!database.isRunning()) {
            database.start();
        }
        ProcessBuilder builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-jar", jar);
        Map<String, String> env = builder.environment();
        env.put("APPLICATION_DB_URL", database.getJdbcUrl());
        env.put("APPLICATION_DB_USERNAME", database.getUsername());
        env.put("APPLICATION_DB_PASSWORD", database.getPassword());
        env.put("SERVER_PORT", String.valueOf(port));
        env.put("EUREKA_CLIENT_ENABLED", "false");
        env.put("SPRING_PROFILES_ACTIVE", "");
        env.put("INTERVIEW_SERVICE_JWT_PUBLIC_KEY", interviewServicePublicKey);
        env.put("INTERVIEW_FEEDBACK_USER_ACTIONS_ENABLED", String.valueOf(userActionsEnabled));
        for (String service : new String[] {"AUTH", "CANDIDATE", "JOB", "DOCUMENT", "NOTIFICATION"}) {
            env.put(service + "_SERVICE_URL", "http://127.0.0.1:9");
        }
        env.put("ACCOUNT_PROVISIONING_RELAY_ENABLED", "false");
        Path logs = Path.of("target", "e2e-application-service.log");
        Files.createDirectories(logs.getParent());
        builder.redirectErrorStream(true);
        builder.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(logs.toString())));
        process = builder.start();
        Runtime.getRuntime().addShutdownHook(new Thread(this::destroy));
        runningKey = interviewServicePublicKey;
        runningFlag = userActionsEnabled;
        waitUntilHealthy();
    }

    public synchronized void stop() throws InterruptedException {
        if (process != null) {
            process.destroyForcibly();
            process.waitFor();
            process = null;
        }
    }

    public synchronized void stopAll() throws InterruptedException {
        stop();
        database.stop();
    }

    private void destroy() {
        if (process != null) {
            process.destroyForcibly();
        }
    }

    private void waitUntilHealthy() throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(180).toNanos();
        HttpRequest health = HttpRequest.newBuilder(URI.create(baseUrl() + "/actuator/health"))
                .timeout(Duration.ofSeconds(2)).build();
        while (System.nanoTime() < deadline) {
            if (!process.isAlive()) {
                throw new IllegalStateException("application-service exited with " + process.exitValue()
                        + "; see target/e2e-application-service.log");
            }
            try {
                if (http.send(health, HttpResponse.BodyHandlers.discarding()).statusCode() == 200) {
                    return;
                }
            } catch (IOException notYet) {
                // Still starting.
            }
            Thread.sleep(500);
        }
        throw new IllegalStateException("application-service did not become healthy; see target/e2e-application-service.log");
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
