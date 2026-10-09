package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;

class PactBrokerIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private static final Path EVIDENCE = Path.of("target", "pact-broker").toAbsolutePath();

    @Test
    void publishedImmutableVersionsVerifyAndBreakingResponseBlocksDeployment() throws Exception {
        Files.createDirectories(EVIDENCE);
        Path root = Path.of("..").toAbsolutePath().normalize();
        // The reactor has already passed consumer and local provider tests before entering this
        // integration test.
        String source = verifiedSourceSnapshot(root);
        try (var network = Network.newNetwork();
                var kafka = new KafkaContainer("apache/kafka:4.3.1");
                var rabbit =
                        new GenericContainer<>("rabbitmq:4.3.6-management")
                                .withExposedPorts(5672)
                                .waitingFor(
                                        Wait.forLogMessage(".*Server startup complete.*\\n", 1));
                var db =
                        new GenericContainer<>("postgres:18.6")
                                .withNetwork(network)
                                .withNetworkAliases("pact-postgres")
                                .withEnv("POSTGRES_DB", "pact")
                                .withEnv("POSTGRES_USER", "quarkus")
                                .withEnv("POSTGRES_PASSWORD", "quarkus")
                                .withExposedPorts(5432);
                var broker =
                        new GenericContainer<>("pactfoundation/pact-broker:3.0.0-pactbroker2.121.2")
                                .withNetwork(network)
                                .withEnv(
                                        "PACT_BROKER_DATABASE_URL",
                                        "postgres://quarkus:quarkus@pact-postgres/pact")
                                .withEnv("PACT_BROKER_LOG_LEVEL", "INFO")
                                .withExposedPorts(9292)
                                .waitingFor(
                                        Wait.forHttp("/diagnostic/status/heartbeat")
                                                .withStartupTimeout(Duration.ofSeconds(90)))) {
            Startables.deepStart(db, kafka, rabbit).join();
            assertEquals(
                    0, db.execInContainer("createdb", "-U", "quarkus", "workshop").getExitCode());
            assertEquals(
                    0, db.execInContainer("createdb", "-U", "quarkus", "orders").getExitCode());
            broker.start();
            String jdbc =
                    "jdbc:postgresql://"
                            + db.getHost()
                            + ":"
                            + db.getMappedPort(5432)
                            + "/workshop";
            String brokerUrl = "http://" + broker.getHost() + ":" + broker.getMappedPort(9292);
            int port = port();
            var app =
                    new ProcessBuilder(
                                    Path.of(System.getProperty("java.home"), "bin", "java")
                                            .toString(),
                                    "-Dquarkus.http.port=" + port,
                                    "-Dtraining.auth.enabled=false",
                                    "-Dmp.jwt.verify.publickey.location="
                                            + RegressionSecurity.publicKeyLocation(),
                                    "-Dproducts.seed.count=5",
                                    "-Dquarkus.datasource.jdbc.url=" + jdbc,
                                    "-Dquarkus.otel.sdk.disabled=true",
                                    "-jar",
                                    root.resolve(
                                                    "product-service/target/quarkus-app/quarkus-run.jar")
                                            .toString())
                            .redirectErrorStream(true)
                            .redirectOutput(EVIDENCE.resolve("product.log").toFile())
                            .start();
            HttpServer breaking = null;
            Process consumer = null;
            try {
                ready(app, port);
                assertEquals(
                        0,
                        cli(
                                root,
                                brokerUrl,
                                "publish",
                                List.of(
                                        "-v",
                                        root.resolve("order-service/target/pacts") + ":/pacts:ro"),
                                "publish",
                                "/pacts",
                                "--consumer-app-version",
                                source,
                                "--branch",
                                "verified-lab"));
                assertEquals(
                        0,
                        cli(
                                root,
                                brokerUrl,
                                "environment",
                                List.of(),
                                "create-environment",
                                "--name",
                                "workshop",
                                "--display-name",
                                "Workshop"));
                verify(root, brokerUrl, jdbc, port, source, true, "good");
                // A live Product process is deployed to this isolated test environment before
                // recording its version.
                assertEquals(
                        0,
                        cli(
                                root,
                                brokerUrl,
                                "record-product",
                                List.of(),
                                "record-deployment",
                                "--pacticipant",
                                "products",
                                "--version",
                                source,
                                "--environment",
                                "workshop"));
                assertEquals(
                        0,
                        cli(
                                root,
                                brokerUrl,
                                "can-good",
                                List.of(),
                                "can-i-deploy",
                                "--pacticipant",
                                "orders",
                                "--version",
                                source,
                                "--to-environment",
                                "workshop"));
                int consumerPort = port();
                consumer =
                        new ProcessBuilder(
                                        Path.of(System.getProperty("java.home"), "bin", "java")
                                                .toString(),
                                        "-Dquarkus.http.port=" + consumerPort,
                                        "-Dtraining.auth.enabled=false",
                                        "-Dmp.jwt.verify.publickey.location="
                                                + RegressionSecurity.publicKeyLocation(),
                                        "-Dquarkus.datasource.jdbc.url="
                                                + jdbc.replace("/workshop", "/orders"),
                                        "-Dkafka.bootstrap.servers=" + kafka.getBootstrapServers(),
                                        "-Drabbitmq-host=" + rabbit.getHost(),
                                        "-Drabbitmq-port=" + rabbit.getMappedPort(5672),
                                        "-Dquarkus.rest-client.product-api.url=http://localhost:"
                                                + port,
                                        "-Dquarkus.otel.sdk.disabled=true",
                                        "-jar",
                                        root.resolve(
                                                        "order-service/target/quarkus-app/quarkus-run.jar")
                                                .toString())
                                .redirectErrorStream(true)
                                .redirectOutput(EVIDENCE.resolve("order.log").toFile())
                                .start();
                ready(consumer, consumerPort);
                long orderId =
                        JSON.readTree(
                                        request(consumerPort, "/orders", "{\"customerId\":42}")
                                                .body())
                                .asLong();
                assertEquals(
                        200,
                        request(
                                        consumerPort,
                                        "/orders/" + orderId + "/items",
                                        "{\"productId\":1,\"quantity\":{\"value\":2},\"price\":{\"value\":\"1\",\"currency\":\"USD\"}}")
                                .statusCode());
                assertEquals(
                        200,
                        request(
                                        consumerPort,
                                        "/orders/" + orderId + "/items",
                                        "{\"productId\":1000000,\"quantity\":{\"value\":1},\"price\":{\"value\":\"7\",\"currency\":\"USD\"}}")
                                .statusCode());
                assertEquals(
                        200,
                        HTTP.send(
                                        HttpRequest.newBuilder(
                                                        URI.create(
                                                                "http://localhost:"
                                                                        + consumerPort
                                                                        + "/orders/sync/prices"))
                                                .timeout(Duration.ofSeconds(10))
                                                .PUT(HttpRequest.BodyPublishers.noBody())
                                                .build(),
                                        HttpResponse.BodyHandlers.ofString())
                                .statusCode());
                var state = JSON.readTree(request(consumerPort, "/orders/" + orderId, null).body());
                var prices = new HashMap<Long, String>();
                state.path("items")
                        .forEach(
                                item ->
                                        prices.put(
                                                item.path("productId").asLong(),
                                                item.path("price").path("value").asText()));
                assertEquals("9007199254740993", prices.get(1L));
                assertEquals("7", prices.get(1000000L));
                assertEquals(
                        0,
                        cli(
                                root,
                                brokerUrl,
                                "record-consumer",
                                List.of(),
                                "record-deployment",
                                "--pacticipant",
                                "orders",
                                "--version",
                                source,
                                "--environment",
                                "workshop"));
                // Both applications have executed the published successful/missing-product flow and
                // remain running.
                String broken = breakingSnapshot(source);
                Path proxyConfig =
                        Path.of(Files.readString(EVIDENCE.resolve("snapshot-path.txt")))
                                .resolve("pact-proxy.json");
                breaking = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                breaking.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
                breaking.createContext(
                        "/",
                        exchange -> {
                            try {
                                var response =
                                        HTTP.send(
                                                HttpRequest.newBuilder(
                                                                URI.create(
                                                                        "http://127.0.0.1:"
                                                                                + port
                                                                                + exchange
                                                                                        .getRequestURI()))
                                                        .timeout(Duration.ofSeconds(3))
                                                        .GET()
                                                        .build(),
                                                HttpResponse.BodyHandlers.ofString());
                                String body = response.body();
                                if (response.statusCode() == 200) {
                                    var node = JSON.readTree(body);
                                    ((ObjectNode) node)
                                            .remove(
                                                    JSON.readTree(Files.readString(proxyConfig))
                                                            .path("removeField")
                                                            .asText());
                                    body = JSON.writeValueAsString(node);
                                }
                                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                                exchange.getResponseHeaders()
                                        .set("Content-Type", "application/json");
                                exchange.sendResponseHeaders(response.statusCode(), bytes.length);
                                exchange.getResponseBody().write(bytes);
                            } catch (Exception failure) {
                                exchange.sendResponseHeaders(502, -1);
                            } finally {
                                exchange.close();
                            }
                        });
                breaking.start();
                verify(
                        root,
                        brokerUrl,
                        jdbc,
                        breaking.getAddress().getPort(),
                        broken,
                        false,
                        "breaking");
                assertNotEquals(
                        0,
                        cli(
                                root,
                                brokerUrl,
                                "can-breaking",
                                List.of(),
                                "can-i-deploy",
                                "--pacticipant",
                                "products",
                                "--version",
                                broken,
                                "--to-environment",
                                "workshop"));
                assertEquals(
                        0,
                        cli(
                                root,
                                brokerUrl,
                                "can-restored",
                                List.of(),
                                "can-i-deploy",
                                "--pacticipant",
                                "products",
                                "--version",
                                source,
                                "--to-environment",
                                "workshop"));
                Files.writeString(
                        EVIDENCE.resolve("evidence.txt"),
                        "PASS consumer version="
                                + source
                                + "; broker interactions=2; real Product and explicit JDBC provider"
                                + " states; good deployment compatible; response without price"
                                + " fails verifier and can-i-deploy; restored version compatible;"
                                + " breaking version="
                                + broken
                                + "\n");
            } finally {
                if (breaking != null) {
                    breaking.stop(0);
                }
                // No environment entry should claim that a process still runs after this test.
                try {
                    cli(
                            root,
                            brokerUrl,
                            "undeploy-consumer",
                            List.of(),
                            "record-undeployment",
                            "--pacticipant",
                            "orders",
                            "--environment",
                            "workshop");
                } catch (Exception | AssertionError cleanupFailure) {
                }
                try {
                    cli(
                            root,
                            brokerUrl,
                            "undeploy-product",
                            List.of(),
                            "record-undeployment",
                            "--pacticipant",
                            "products",
                            "--environment",
                            "workshop");
                } catch (Exception | AssertionError cleanupFailure) {
                }
                if (consumer != null) {
                    consumer.destroy();
                    if (!consumer.waitFor(5, TimeUnit.SECONDS)) {
                        consumer.destroyForcibly();
                        consumer.waitFor(5, TimeUnit.SECONDS);
                    }
                }
                app.destroy();
                if (!app.waitFor(5, TimeUnit.SECONDS)) {
                    app.destroyForcibly();
                    assertTrue(app.waitFor(5, TimeUnit.SECONDS));
                }
                Files.writeString(EVIDENCE.resolve("broker.log"), broker.getLogs());
            }
        }
    }

    private static String verifiedSourceSnapshot(Path root) throws Exception {
        Path fixture = Files.createTempDirectory("pact-verified-source-");
        String files =
                command(
                        root,
                        EVIDENCE.resolve("source-files.log"),
                        List.of("git", "ls-files", "--cached", "--others", "--exclude-standard"),
                        0);
        for (String name : files.lines().filter(s -> !s.isBlank()).toList()) {
            Path source = root.resolve(name);
            if (!Files.isRegularFile(source)) {
                continue;
            }
            Path target = fixture.resolve(name);
            Files.createDirectories(target.getParent());
            Files.copy(source, target);
        }
        command(
                fixture,
                EVIDENCE.resolve("snapshot-init.log"),
                List.of("git", "init", "-b", "verified-lab"),
                0);
        command(fixture, EVIDENCE.resolve("snapshot-add.log"), List.of("git", "add", "-A"), 0);
        command(
                fixture,
                EVIDENCE.resolve("snapshot-commit.log"),
                List.of(
                        "git",
                        "-c",
                        "user.name=Pact verification",
                        "-c",
                        "user.email=pact@localhost",
                        "commit",
                        "-m",
                        "Verified source snapshot"),
                0);
        String sha =
                command(
                                fixture,
                                EVIDENCE.resolve("source-sha.log"),
                                List.of("git", "rev-parse", "HEAD"),
                                0)
                        .trim();
        Files.writeString(EVIDENCE.resolve("snapshot-path.txt"), fixture.toString());
        return sha;
    }

    private static String breakingSnapshot(String good) throws Exception {
        Path fixture = Path.of(Files.readString(EVIDENCE.resolve("snapshot-path.txt")));
        Files.writeString(
                fixture.resolve("pact-proxy.json"),
                JSON.writeValueAsString(Map.of("removeField", "price", "upstreamSource", good)));
        command(
                fixture,
                EVIDENCE.resolve("breaking-add.log"),
                List.of("git", "add", "pact-proxy.json"),
                0);
        command(
                fixture,
                EVIDENCE.resolve("breaking-source.log"),
                List.of(
                        "git",
                        "-c",
                        "user.name=Pact verification",
                        "-c",
                        "user.email=pact@localhost",
                        "commit",
                        "-m",
                        "Response transformation removes price"),
                0);
        return command(
                        fixture,
                        EVIDENCE.resolve("breaking-sha.log"),
                        List.of("git", "rev-parse", "HEAD"),
                        0)
                .trim();
    }

    private static void verify(
            Path root,
            String broker,
            String jdbc,
            int port,
            String version,
            boolean expected,
            String label)
            throws Exception {
        var args =
                new ArrayList<>(
                        List.of(
                                "mvn",
                                "-B",
                                "-f",
                                root.resolve("product-service/pom.xml").toString(),
                                "-Dtest=ProductPactBrokerTest",
                                "-Dpactbroker.url=" + broker,
                                "-Dpact.verifier.publishResults=true",
                                "-Dpact.provider.version=" + version,
                                "-Dpact.provider.branch=verified-lab",
                                "-Dpact.provider.port=" + port,
                                "-Dpact.state.jdbc.url=" + jdbc,
                                "-Dpact.state.jdbc.user=quarkus",
                                "-Dpact.state.jdbc.password=quarkus",
                                "test"));
        Path log = EVIDENCE.resolve(label + "-verification.log");
        int exit = run(root, log, args, 180);
        assertEquals(expected, exit == 0, Files.readString(log));
        if (!expected) {
            String result = Files.readString(log);
            assertTrue(
                    result.contains("price")
                            && result.lines()
                                    .anyMatch(
                                            line ->
                                                    line.contains("has a matching body")
                                                            && line.contains("FAILED")),
                    "Expected field mismatch, not a bootstrap error: " + log);
        }
    }

    private static int cli(
            Path root, String broker, String label, List<String> options, String... args)
            throws Exception {
        var command = new ArrayList<>(List.of("docker", "run", "--rm", "--network", "host"));
        command.addAll(options);
        command.add("pactfoundation/pact-cli:1.5.0.5");
        command.add("pact-broker");
        command.addAll(List.of(args));
        command.addAll(List.of("--broker-base-url", broker));
        return run(root, EVIDENCE.resolve(label + ".log"), command, 90);
    }

    private static String command(Path cwd, Path log, List<String> args, int expected)
            throws Exception {
        assertEquals(expected, run(cwd, log, args, 60), Files.readString(log));
        return Files.readString(log);
    }

    private static int run(Path cwd, Path log, List<String> args, int seconds) throws Exception {
        var process =
                new ProcessBuilder(args)
                        .directory(cwd.toFile())
                        .redirectErrorStream(true)
                        .redirectOutput(log.toFile())
                        .start();
        try {
            assertTrue(process.waitFor(seconds, TimeUnit.SECONDS), "Timeout: " + log);
            return process.exitValue();
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private static HttpResponse<String> request(int port, String path, String body)
            throws Exception {
        var request =
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                        .timeout(Duration.ofSeconds(10));
        if (body == null) {
            request.GET();
        } else {
            request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static int port() throws Exception {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static void ready(Process app, int port) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        while (System.nanoTime() < deadline) {
            assertTrue(app.isAlive(), Files.readString(EVIDENCE.resolve("product.log")));
            try {
                if (HTTP.send(
                                        HttpRequest.newBuilder(
                                                        URI.create(
                                                                "http://localhost:"
                                                                        + port
                                                                        + "/q/health/ready"))
                                                .timeout(Duration.ofSeconds(2))
                                                .GET()
                                                .build(),
                                        HttpResponse.BodyHandlers.ofString())
                                .statusCode()
                        == 200) {
                    return;
                }
            } catch (java.io.IOException transientFailure) {
            }
            Thread.sleep(100);
        }
        fail("Product startup timeout");
    }
}
