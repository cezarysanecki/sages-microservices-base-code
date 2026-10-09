package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;

class GatewayHttp2IT {
    private static final HttpClient HTTP =
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_2).build();
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void actualQuarkusHttp2UpstreamWorksThroughGateway() throws Exception {
        var processes = new ArrayList<Process>();
        try (var db =
                        new GenericContainer<>("postgres:18.6")
                                .withExposedPorts(5432)
                                .withEnv("POSTGRES_DB", "workshop")
                                .withEnv("POSTGRES_USER", "quarkus")
                                .withEnv("POSTGRES_PASSWORD", "quarkus");
                var kafka = new KafkaContainer("apache/kafka:4.3.1");
                var rabbit =
                        new GenericContainer<>("rabbitmq:4.3.6-management")
                                .withExposedPorts(5672)
                                .waitingFor(
                                        Wait.forLogMessage(".*Server startup complete.*\\n", 1));
                var consul =
                        new GenericContainer<>("hashicorp/consul:2.0.4")
                                .withExposedPorts(8500)
                                .withCommand("agent", "-dev", "-client=0.0.0.0")
                                .waitingFor(Wait.forHttp("/v1/status/leader"))) {
            Startables.deepStart(db, kafka, rabbit, consul).join();
            int orderPort = port();
            int gatewayPort = port();
            String host;
            try (var socket = new DatagramSocket()) {
                socket.connect(InetAddress.getByName("1.1.1.1"), 53);
                host = socket.getLocalAddress().getHostAddress();
            }
            String consulUrl = "http://" + consul.getHost() + ":" + consul.getMappedPort(8500);
            try {
                processes.add(
                        launch(
                                "order-service",
                                orderPort,
                                List.of(
                                        "-Dquarkus.datasource.jdbc.url=jdbc:postgresql://"
                                                + db.getHost()
                                                + ":"
                                                + db.getMappedPort(5432)
                                                + "/workshop",
                                        "-Dkafka.bootstrap.servers=" + kafka.getBootstrapServers(),
                                        "-Drabbitmq-host=" + rabbit.getHost(),
                                        "-Drabbitmq-port=" + rabbit.getMappedPort(5672),
                                        "-Dservice.registration.enabled=true",
                                        "-Dservice.registration.host=" + host,
                                        "-Dservice.registration.consul-url=" + consulUrl)));
                processes.add(
                        launch(
                                "api-gateway",
                                gatewayPort,
                                List.of(
                                        "-Dquarkus.rest-client.consul-service-discovery.url="
                                                + consulUrl)));
                await("http://127.0.0.1:" + orderPort + "/q/health/ready", processes);
                await("http://127.0.0.1:" + gatewayPort + "/q/health/ready", processes);
                long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
                while (JSON.readTree(
                                        send(
                                                        consulUrl
                                                                + "/v1/health/service/order-service?passing=true",
                                                        null)
                                                .body())
                                .size()
                        != 1) {
                    assertTrue(System.nanoTime() < deadline, "Consul registration not healthy");
                    Thread.sleep(100);
                }
                var direct =
                        send("http://127.0.0.1:" + orderPort + "/orders", "{\"customerId\":19001}");
                assertEquals(200, direct.statusCode(), direct.body());
                assertEquals(HttpClient.Version.HTTP_2, direct.version());
                var proxied =
                        send(
                                "http://127.0.0.1:" + gatewayPort + "/gateway/order-service/orders",
                                "{\"customerId\":19002}");
                assertEquals(200, proxied.statusCode(), proxied.body());
                assertEquals(HttpClient.Version.HTTP_2, proxied.version());
                long id = JSON.readTree(proxied.body()).asLong();
                var read =
                        send(
                                "http://127.0.0.1:"
                                        + gatewayPort
                                        + "/gateway/order-service/orders/"
                                        + id,
                                null);
                assertEquals(200, read.statusCode(), read.body());
                assertEquals(
                        19002,
                        JSON.readTree(read.body()).path("order").path("customerId").asLong());
                assertTrue(read.headers().firstValue("X-Request-ID").isPresent());
            } finally {
                for (var process : processes) {
                    process.destroy();
                    if (!process.waitFor(5, TimeUnit.SECONDS)) {
                        process.destroyForcibly();
                    }
                }
            }
        }
    }

    private static int port() throws Exception {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static Process launch(String module, int port, List<String> settings) throws Exception {
        Files.createDirectories(Path.of("target"));
        var command =
                new ArrayList<>(
                        List.of(
                                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                "-Dquarkus.http.host=0.0.0.0",
                                "-Dtraining.auth.enabled=false",
                                "-Dmp.jwt.verify.publickey.location="
                                        + RegressionSecurity.publicKeyLocation(),
                                "-Dquarkus.http.port=" + port));
        command.addAll(settings);
        command.add("-Dquarkus.otel.sdk.disabled=true");
        command.add("-jar");
        command.add(
                Path.of("..", module, "target", "quarkus-app", "quarkus-run.jar")
                        .toAbsolutePath()
                        .toString());
        return new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(Path.of("target", module + "-http2.log").toFile())
                .start();
    }

    private static HttpResponse<String> send(String url, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(4));
        if (body == null) {
            request.GET();
        } else {
            request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void await(String url, List<Process> processes) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
        while (System.nanoTime() < deadline) {
            assertTrue(
                    processes.stream().allMatch(Process::isAlive),
                    "Application process failed: inspect target/*-http2.log");
            try {
                if (send(url, null).statusCode() == 200) {
                    return;
                }
            } catch (java.io.IOException ignored) {
            }
            Thread.sleep(100);
        }
        fail("Not ready: " + url);
    }
}
