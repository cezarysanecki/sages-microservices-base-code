package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;

class HealthIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private static final Path LOG = Path.of("target", "health");

    @Test
    void databaseLossChangesReadinessAndConsulRoutingButNeverLivenessOrCompletedStartup()
            throws Exception {
        Files.createDirectories(LOG);
        try (var db =
                        new GenericContainer<>("postgres:18.6")
                                .withEnv("POSTGRES_DB", "workshop")
                                .withEnv("POSTGRES_USER", "quarkus")
                                .withEnv("POSTGRES_PASSWORD", "quarkus")
                                .withExposedPorts(5432);
                var consul =
                        new GenericContainer<>("hashicorp/consul:2.0.4")
                                .withExposedPorts(8500)
                                .withCommand("agent", "-dev", "-client=0.0.0.0")
                                .waitingFor(Wait.forHttp("/v1/status/leader"));
                var kafka = new KafkaContainer("apache/kafka:4.3.1");
                var rabbit =
                        new GenericContainer<>("rabbitmq:4.3.6-management")
                                .withExposedPorts(5672)
                                .waitingFor(
                                        Wait.forLogMessage(".*Server startup complete.*\\n", 1))) {
            int dbPort = port();
            db.withCreateContainerCmdModifier(
                    cmd ->
                            cmd.getHostConfig()
                                    .withPortBindings(
                                            new PortBinding(
                                                    Ports.Binding.bindPort(dbPort),
                                                    new ExposedPort(5432))));
            Startables.deepStart(db, consul, kafka, rabbit).join();
            int port = port();
            String host;
            try (var socket = new DatagramSocket()) {
                socket.connect(InetAddress.getByName("1.1.1.1"), 53);
                host = socket.getLocalAddress().getHostAddress();
            }
            String consulUrl = "http://" + consul.getHost() + ":" + consul.getMappedPort(8500);
            var app =
                    new ProcessBuilder(
                                    Path.of(System.getProperty("java.home"), "bin", "java")
                                            .toString(),
                                    "-Dquarkus.http.port=" + port,
                                    "-Dquarkus.http.host=0.0.0.0",
                                    "-Dtraining.auth.enabled=false",
                                    "-Dmp.jwt.verify.publickey.location="
                                            + RegressionSecurity.publicKeyLocation(),
                                    "-Dquarkus.datasource.jdbc.url=jdbc:postgresql://"
                                            + db.getHost()
                                            + ":"
                                            + db.getMappedPort(5432)
                                            + "/workshop?connectTimeout=1&socketTimeout=1",
                                    "-Dquarkus.datasource.jdbc.acquisition-timeout=1s",
                                    "-Dkafka.bootstrap.servers=" + kafka.getBootstrapServers(),
                                    "-Drabbitmq-host=" + rabbit.getHost(),
                                    "-Drabbitmq-port=" + rabbit.getMappedPort(5672),
                                    "-Dservice.registration.enabled=true",
                                    "-Dservice.registration.host=" + host,
                                    "-Dservice.registration.consul-url=" + consulUrl,
                                    "-Dquarkus.otel.sdk.disabled=true",
                                    "-jar",
                                    Path.of(
                                                    "..",
                                                    "order-service",
                                                    "target",
                                                    "quarkus-app",
                                                    "quarkus-run.jar")
                                            .toAbsolutePath()
                                            .toString())
                            .redirectErrorStream(true)
                            .redirectOutput(LOG.resolve("order.log").toFile())
                            .start();
            try {
                await(app, port, "ready", 200);
                check(port, "started", 200, "UP", "before");
                check(port, "live", 200, "UP", "before");
                check(port, "ready", 200, "UP", "before");
                awaitRoutes(consulUrl, 1);
                var checks = JSON.readTree(get(consulUrl + "/v1/agent/checks").body());
                assertTrue(checks.toString().contains("/q/health/ready"), checks.toString());
                long orderId = create(port);
                assertTrue(orderId > 0);
                db.getDockerClient().stopContainerCmd(db.getContainerId()).withTimeout(1).exec();
                await(app, port, "ready", 503);
                var unavailable = check(port, "ready", 503, "DOWN", "database-stopped");
                boolean datasourceDown = false;
                for (var check : unavailable.path("checks")) {
                    if (check.path("name").asText().toLowerCase().contains("database")
                            && check.path("status").asText().equals("DOWN")) {
                        datasourceDown = true;
                    }
                }
                assertTrue(datasourceDown, unavailable.toString());
                check(port, "live", 200, "UP", "database-stopped");
                check(port, "started", 200, "UP", "database-stopped");
                assertTrue(app.isAlive());
                awaitRoutes(consulUrl, 0);
                db.getDockerClient().startContainerCmd(db.getContainerId()).exec();
                await(app, port, "ready", 200);
                check(port, "ready", 200, "UP", "recovered");
                check(port, "live", 200, "UP", "recovered");
                check(port, "started", 200, "UP", "recovered");
                awaitRoutes(consulUrl, 1);
                var stored = get("http://localhost:" + port + "/orders/" + orderId);
                assertEquals(200, stored.statusCode(), stored.body());
                Files.writeString(
                        LOG.resolve("evidence.txt"),
                        "PASS: separate startup/live/ready; database stop => datasource readiness"
                            + " DOWN and no passing Consul route; live+started stay UP and JVM PID"
                            + " unchanged; same database restart => UP and passing route without"
                            + " application restart; stored order still readable\n");
            } finally {
                app.destroy();
                if (!app.waitFor(5, TimeUnit.SECONDS)) {
                    app.destroyForcibly();
                    assertTrue(app.waitFor(5, TimeUnit.SECONDS));
                }
            }
        }
    }

    private static JsonNode check(int port, String kind, int status, String health, String label)
            throws Exception {
        var response = get("http://localhost:" + port + "/q/health/" + kind);
        assertEquals(status, response.statusCode(), response.body());
        var body = JSON.readTree(response.body());
        assertEquals(health, body.path("status").asText());
        Files.writeString(LOG.resolve(label + "-" + kind + ".json"), response.body());
        return body;
    }

    private static HttpResponse<String> get(String url) throws Exception {
        return HTTP.send(
                HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(4))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static long create(int port) throws Exception {
        var response =
                HTTP.send(
                        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/orders"))
                                .timeout(Duration.ofSeconds(4))
                                .header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString("{\"customerId\":42}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        return JSON.readTree(response.body()).asLong();
    }

    private static void await(Process app, int port, String kind, int expected) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        while (System.nanoTime() < deadline) {
            assertTrue(app.isAlive(), Files.readString(LOG.resolve("order.log")));
            try {
                if (get("http://localhost:" + port + "/q/health/" + kind).statusCode()
                        == expected) {
                    return;
                }
            } catch (java.io.IOException temporaryFailure) {
            }
            Thread.sleep(200);
        }
        fail("Health timeout: " + kind + " expected " + expected);
    }

    private static void awaitRoutes(String consul, int expected) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline) {
            if (JSON.readTree(get(consul + "/v1/health/service/order-service?passing=true").body())
                            .size()
                    == expected) {
                return;
            }
            Thread.sleep(200);
        }
        fail("Consul passing count expected " + expected);
    }

    private static int port() throws Exception {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
