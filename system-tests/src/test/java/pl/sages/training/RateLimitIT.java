package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;

class RateLimitIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final List<Process> processes = new ArrayList<>();

    @Test
    void twoRealReplicasCompareLocalAndAtomicClientQuotasAndReleaseBulkheadAfterFailures()
            throws Exception {
        Files.createDirectories(Path.of("target", "limits"));
        try (var db =
                        new GenericContainer<>("postgres:18.6")
                                .withExposedPorts(5432)
                                .withEnv("POSTGRES_DB", "workshop")
                                .withEnv("POSTGRES_USER", "quarkus")
                                .withEnv("POSTGRES_PASSWORD", "quarkus");
                var redis =
                        new GenericContainer<>("redis:8.10.2")
                                .withExposedPorts(6379)
                                .waitingFor(
                                        Wait.forLogMessage(
                                                ".*Ready to accept connections.*\\n", 1))) {
            Startables.deepStart(db, redis).join();
            int a = port();
            int b = port();
            try {
                launch("a", a, db, redis, true, false, null);
                launch("b", b, db, redis, false, false, null);
                ready(a);
                ready(b);
                // One bean/method quota per process, independent of the caller header.
                assertBurst(List.of(a), "local", "A", 10, 1, 5);
                restart(db, redis, a, b);
                assertBurst(List.of(a, b), "local", "A", 10, 1, 10);
                assertBurst(List.of(a, b), "local", "B", 10, 1, 0);
                assertBurst(List.of(a, b), "shared", "A", 10, 1, 5);
                assertBurst(List.of(a, b), "shared", "B", 10, 1, 5);
                long before = ttl(redis, "A");
                assertEquals(429, send(a, "/limits/shared", "A", null).statusCode());
                long after = ttl(redis, "A");
                assertTrue(after > 0 && after < before, "Denials must not refresh TTL");
                stop(processes.remove(1));
                launch("b-restart", b, db, redis, false, false, null);
                ready(b);
                assertEquals(429, send(b, "/limits/shared", "A", null).statusCode());
                for (int round = 0; round < 10; round++) {
                    reset(redis);
                    assertBurst(List.of(a, b), "shared", "A", 60, 20, 5);
                }
                assertEquals(
                        "5",
                        redis.execInContainer("redis-cli", "GET", key("A")).getStdout().trim());
                assertEquals(
                        "1",
                        redis.execInContainer("redis-cli", "PEXPIRE", key("A"), "250")
                                .getStdout()
                                .trim());
                Thread.sleep(350);
                assertBurst(List.of(a, b), "shared", "A", 10, 1, 5);
                reset(redis);
                redis.getDockerClient().pauseContainerCmd(redis.getContainerId()).exec();
                try {
                    long begin = System.nanoTime();
                    var failure = send(a, "/limits/shared", "A", null);
                    assertEquals(503, failure.statusCode());
                    assertEquals("1", failure.headers().firstValue("Retry-After").orElseThrow());
                    assertTrue((System.nanoTime() - begin) / 1_000_000 < 2000);
                } finally {
                    redis.getDockerClient().unpauseContainerCmd(redis.getContainerId()).exec();
                }
                assertBurst(List.of(a, b), "shared", "A", 10, 1, 5);
                reset(redis);
                redis.execInContainer("redis-cli", "SET", key("A"), "2");
                assertEquals(503, send(a, "/limits/shared", "A", null).statusCode());
                reset(redis);
                var invalid = send(a, "/limits/shared", "untrusted", null);
                assertEquals(400, invalid.statusCode());
                assertEquals("a", invalid.headers().firstValue("X-Instance").orElseThrow());
                var cli =
                        new ProcessBuilder(
                                        Path.of(System.getProperty("java.home"), "bin", "java")
                                                .toString(),
                                        Path.of("..", "Burst.java").toAbsolutePath().toString(),
                                        "shared",
                                        "A",
                                        "5",
                                        "60",
                                        "20",
                                        a + "," + b)
                                .redirectErrorStream(true)
                                .redirectOutput(
                                        Path.of("target", "limits", "burst-cli.log").toFile())
                                .start();
                assertTrue(cli.waitFor(20, TimeUnit.SECONDS));
                assertEquals(
                        0,
                        cli.exitValue(),
                        Files.readString(Path.of("target", "limits", "burst-cli.log")));
                var bulk = burst(List.of(a, b), "bulkhead", "A", 20, 20);
                long accepted = bulk.stream().filter(r -> r.statusCode() == 200).count();
                assertEquals(4, accepted);
                for (var response : bulk) {
                    assertTrue(response.statusCode() == 200 || response.statusCode() == 503);
                    if (response.statusCode() == 503) {
                        assertEquals(
                                "1", response.headers().firstValue("Retry-After").orElseThrow());
                    }
                }
                for (int p : List.of(a, b)) {
                    var stats = JSON.readTree(send(p, "/limits/bulkhead/stats", null, null).body());
                    assertEquals(2, stats.path("maximum").asInt());
                    assertEquals(0, stats.path("active").asInt());
                    assertEquals(
                            503, send(p, "/limits/bulkhead?fail=true", null, null).statusCode());
                    assertEquals(200, send(p, "/limits/bulkhead", null, null).statusCode());
                }
                // Same HTTP endpoints with verified JWTs: arbitrary header cannot buy another
                // quota.
                for (var process : processes) {
                    stop(process);
                }
                processes.clear();
                reset(redis);
                var generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(2048);
                var pair = generator.generateKeyPair();
                Path publicKey = Path.of("target", "limits", "public.pem").toAbsolutePath();
                Files.writeString(
                        publicKey,
                        "-----BEGIN PUBLIC KEY-----\n"
                                + Base64.getMimeEncoder(64, new byte[] {'\n'})
                                        .encodeToString(pair.getPublic().getEncoded())
                                + "\n-----END PUBLIC KEY-----\n");
                launch("secure-a", a, db, redis, false, true, publicKey);
                launch("secure-b", b, db, redis, false, true, publicKey);
                ready(a);
                ready(b);
                String alice = token(pair, "alice", "USER");
                String bob = token(pair, "bob", "USER");
                String viewer = token(pair, "viewer", "VIEWER");
                assertEquals(401, send(a, "/limits/shared", "A", null).statusCode());
                assertEquals(403, send(a, "/limits/shared", "A", viewer).statusCode());
                for (int i = 0; i < 5; i++) {
                    assertEquals(
                            200,
                            send(i % 2 == 0 ? a : b, "/limits/shared", "A", alice).statusCode());
                }
                assertEquals(429, send(b, "/limits/shared", "B", alice).statusCode());
                assertEquals(200, send(a, "/limits/shared", "A", bob).statusCode());
                Files.writeString(
                        Path.of("target", "limits", "evidence.txt"),
                        "PASS: one replica local=5/10; two replicas local=10/10, B=0/10; shared"
                                + " A=5/10, B=5/10; concurrent shared=5/60; TTL/restart/outage;"
                                + " bulkhead=4/20, max=2 per replica, released after failure; JWT"
                                + " subject quotas ignore spoofed headers\n");
            } finally {
                for (var process : processes) {
                    stop(process);
                }
            }
        }
    }

    private void restart(GenericContainer<?> db, GenericContainer<?> redis, int a, int b)
            throws Exception {
        for (var process : processes) {
            stop(process);
        }
        processes.clear();
        launch("a-fresh", a, db, redis, false, false, null);
        launch("b-fresh", b, db, redis, false, false, null);
        ready(a);
        ready(b);
    }

    private void launch(
            String name,
            int port,
            GenericContainer<?> db,
            GenericContainer<?> redis,
            boolean initialize,
            boolean auth,
            Path key)
            throws Exception {
        var command =
                new ArrayList<>(
                        List.of(
                                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                "-Dquarkus.http.port=" + port,
                                "-Dlab.instance="
                                        + ((name.startsWith("b") || name.endsWith("b"))
                                                ? "b"
                                                : "a"),
                                "-Dproducts.seed.count=5",
                                "-Dtraining.auth.enabled=" + auth,
                                "-Dmp.jwt.verify.publickey.location="
                                        + (key == null
                                                ? RegressionSecurity.publicKeyLocation()
                                                : key.toUri()),
                                "-Dquarkus.datasource.jdbc.url=jdbc:postgresql://"
                                        + db.getHost()
                                        + ":"
                                        + db.getMappedPort(5432)
                                        + "/workshop",
                                "-Dquarkus.hibernate-orm.schema-management.strategy="
                                        + (initialize ? "drop-and-create" : "none"),
                                "-Dquarkus.redis.hosts=redis://"
                                        + redis.getHost()
                                        + ":"
                                        + redis.getMappedPort(6379),
                                "-Dquarkus.otel.sdk.disabled=true",
                                "-jar",
                                Path.of(
                                                "..",
                                                "product-service",
                                                "target",
                                                "quarkus-app",
                                                "quarkus-run.jar")
                                        .toAbsolutePath()
                                        .toString()));
        var process =
                new ProcessBuilder(command)
                        .redirectErrorStream(true)
                        .redirectOutput(Path.of("target", "limits", name + ".log").toFile())
                        .start();
        processes.add(process);
        ready(port); // initialize shared schema before starting the next replica
    }

    private void ready(int port) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        while (System.nanoTime() < deadline) {
            assertTrue(processes.stream().allMatch(Process::isAlive), "Inspect target/limits logs");
            try {
                if (send(port, "/q/health/ready", null, null).statusCode() == 200) {
                    return;
                }
            } catch (java.io.IOException unavailable) {
            }
            Thread.sleep(100);
        }
        fail("Product not ready");
    }

    private static void stop(Process process) throws Exception {
        if (!process.isAlive()) {
            return;
        }
        process.destroy();
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            assertTrue(process.waitFor(5, TimeUnit.SECONDS));
        }
    }

    private static String key(String client) {
        return "training:rate-limit:products:" + client;
    }

    private static void reset(GenericContainer<?> redis) throws Exception {
        redis.execInContainer("redis-cli", "DEL", key("A"), key("B"));
    }

    private static long ttl(GenericContainer<?> redis, String client) throws Exception {
        return Long.parseLong(
                redis.execInContainer("redis-cli", "PTTL", key(client)).getStdout().trim());
    }

    private static void assertBurst(
            List<Integer> ports,
            String mode,
            String client,
            int requests,
            int workers,
            int expected)
            throws Exception {
        var results = burst(ports, mode, client, requests, workers);
        assertEquals(expected, results.stream().filter(r -> r.statusCode() == 200).count());
        assertEquals(
                ports.size(),
                results.stream()
                        .map(r -> r.headers().firstValue("X-Instance").orElseThrow())
                        .distinct()
                        .count());
        for (var r : results) {
            assertTrue(
                    r.statusCode() == 200 || r.statusCode() == 429,
                    r.statusCode() + " " + r.body());
            if (r.statusCode() == 429) {
                assertTrue(
                        Long.parseLong(r.headers().firstValue("Retry-After").orElseThrow()) >= 1);
            }
        }
    }

    private static List<HttpResponse<String>> burst(
            List<Integer> ports, String mode, String client, int requests, int workers)
            throws Exception {
        try (var pool = Executors.newFixedThreadPool(workers)) {
            var start = new CountDownLatch(1);
            var futures = new ArrayList<Future<HttpResponse<String>>>();
            for (int i = 0; i < requests; i++) {
                int port = ports.get(i % ports.size());
                futures.add(
                        pool.submit(
                                () -> {
                                    start.await();
                                    return send(port, "/limits/" + mode, client, null);
                                }));
            }
            start.countDown();
            var results = new ArrayList<HttpResponse<String>>();
            for (var future : futures) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }
            return results;
        }
    }

    private static HttpResponse<String> send(int port, String path, String client, String token)
            throws Exception {
        var request =
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                        .timeout(Duration.ofSeconds(5))
                        .GET();
        if (client != null) {
            request.header("X-Lab-Client", client);
        }
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String token(KeyPair pair, String subject, String role) throws Exception {
        var encoder = Base64.getUrlEncoder().withoutPadding();
        String input =
                encoder.encodeToString("{\"alg\":\"RS256\"}".getBytes(StandardCharsets.UTF_8))
                        + "."
                        + encoder.encodeToString(
                                JSON.writeValueAsBytes(
                                        Map.of(
                                                "sub",
                                                subject,
                                                "upn",
                                                subject,
                                                "iss",
                                                "api-gateway",
                                                "aud",
                                                List.of("training-api"),
                                                "groups",
                                                List.of(role),
                                                "iat",
                                                Instant.now().minusSeconds(1).getEpochSecond(),
                                                "exp",
                                                Instant.now().plusSeconds(120).getEpochSecond())));
        var signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(pair.getPrivate());
        signature.update(input.getBytes(StandardCharsets.US_ASCII));
        return input + "." + encoder.encodeToString(signature.sign());
    }

    private static int port() throws Exception {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
