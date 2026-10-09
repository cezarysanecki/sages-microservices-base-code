package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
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
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;

class ServiceDiscoveryIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();

    private record App(String id, int port, Process process) {}

    @Test
    void actualProductReplicasRegisterAndStorkStopsSelectingFailedInstance() throws Exception {
        var apps = new ArrayList<App>();
        try (var orderDb = postgres();
                var productDb = postgres();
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
                                .waitingFor(Wait.forHttp("/v1/status/leader"));
                var redis = new GenericContainer<>("redis:8.10.2").withExposedPorts(6379)) {
            Startables.deepStart(orderDb, productDb, kafka, rabbit, consul, redis).join();
            String advertised = advertisedHost();
            String consulUrl = "http://" + consul.getHost() + ":" + consul.getMappedPort(8500);
            try {
                var first =
                        launch(
                                "product-service",
                                "product-1",
                                productDb,
                                true,
                                advertised,
                                consul,
                                kafka,
                                rabbit);
                apps.add(first);
                awaitHealthy(first);
                var second =
                        launch(
                                "product-service",
                                "product-2",
                                productDb,
                                false,
                                advertised,
                                consul,
                                kafka,
                                rabbit);
                apps.add(second);
                awaitHealthy(second);
                awaitRegistry(consulUrl, "product-service", 2);
                var order =
                        launch(
                                "order-service",
                                "order-1",
                                orderDb,
                                true,
                                advertised,
                                consul,
                                kafka,
                                rabbit);
                apps.add(order);
                awaitHealthy(order);
                awaitRegistry(consulUrl, "order-service", 1);
                long id =
                        JSON.readTree(get("http://127.0.0.1:" + first.port + "/products").body())
                                .path("items")
                                .get(0)
                                .path("id")
                                .asLong();
                var selected = new HashSet<String>();
                for (int attempt = 0; attempt < 10; attempt++) {
                    var response =
                            get("http://127.0.0.1:" + order.port + "/catalog/products/" + id);
                    assertEquals(200, response.statusCode(), response.body());
                    selected.add(response.headers().firstValue("X-Product-Instance").orElseThrow());
                }
                assertEquals(new HashSet<>(List.of("product-1", "product-2")), selected);
                App gateway = launchGateway(consul, redis);
                apps.add(gateway);
                awaitHealthy(gateway);
                String gatewayBase = "http://127.0.0.1:" + gateway.port;
                var created =
                        post(
                                gatewayBase + "/gateway/order-service/orders",
                                "{\"customerId\":210018}");
                assertEquals(200, created.statusCode(), created.body());
                long createdId = JSON.readTree(created.body()).asLong();
                assertEquals(
                        200,
                        post(
                                        gatewayBase
                                                + "/gateway/order-service/orders/"
                                                + createdId
                                                + "/items",
                                        "{\"productId\":"
                                                + id
                                                + ",\"quantity\":{\"value\":2},\"price\":{\"value\":\"9007199254740993\",\"currency\":\"PLN\"}}")
                                .statusCode());
                long readsBefore = productReads(first) + productReads(second);
                var composite = get(gatewayBase + "/order-details/210018");
                assertEquals(200, composite.statusCode(), composite.body());
                JsonNode composition = JSON.readTree(composite.body());
                assertFalse(composition.path("partial").asBoolean());
                assertEquals(
                        createdId,
                        composition.path("orders").get(0).path("order").path("id").asLong());
                assertEquals(
                        "9007199254740993",
                        composition
                                .path("orders")
                                .get(0)
                                .path("items")
                                .get(0)
                                .path("price")
                                .path("value")
                                .asText());
                assertEquals(
                        id,
                        composition
                                .path("orders")
                                .get(0)
                                .path("products")
                                .get(0)
                                .path("productId")
                                .asLong());
                assertEquals(readsBefore + 1, productReads(first) + productReads(second));
                assertEquals(200, get(gatewayBase + "/order-details/210018").statusCode());
                assertEquals(
                        readsBefore + 1,
                        productReads(first) + productReads(second),
                        "Warm composition must not call either Product replica");
                assertEquals(
                        204,
                        HTTP.send(
                                        HttpRequest.newBuilder(
                                                        URI.create(
                                                                gatewayBase
                                                                        + "/cache/products/"
                                                                        + id))
                                                .DELETE()
                                                .build(),
                                        HttpResponse.BodyHandlers.discarding())
                                .statusCode());
                assertEquals(200, get(gatewayBase + "/order-details/210018").statusCode());
                assertEquals(
                        readsBefore + 2,
                        productReads(first) + productReads(second),
                        "Invalidation forces a fresh Product read");
                first.process.destroyForcibly();
                assertTrue(first.process.waitFor(10, TimeUnit.SECONDS));
                awaitRegistry(consulUrl, "product-service", 1);
                Thread.sleep(1500); // discovery refresh is 1 second; readiness poll completed above
                for (int attempt = 0; attempt < 20; attempt++) {
                    var response =
                            get("http://127.0.0.1:" + order.port + "/catalog/products/" + id);
                    assertEquals(200, response.statusCode(), response.body());
                    assertEquals(
                            "product-2",
                            response.headers().firstValue("X-Product-Instance").orElseThrow());
                }
                JsonNode passing =
                        JSON.readTree(
                                get(consulUrl + "/v1/health/service/product-service?passing=true")
                                        .body());
                JsonNode all =
                        JSON.readTree(get(consulUrl + "/v1/health/service/product-service").body());
                assertEquals(1, passing.size());
                assertEquals(
                        2,
                        all.size(),
                        "Hard stop must be excluded by health, not only graceful deregistration");
                Files.writeString(
                        Path.of("target", "discovery-evidence.json"),
                        JSON.writerWithDefaultPrettyPrinter()
                                .writeValueAsString(
                                        java.util.Map.of(
                                                "initialInstances",
                                                selected,
                                                "remainingPassing",
                                                passing,
                                                "catalogAfterHardStop",
                                                all)));
                second.process.destroy();
                assertTrue(second.process.waitFor(10, TimeUnit.SECONDS));
                awaitRegistry(consulUrl, "product-service", 0);
                assertEquals(
                        1,
                        JSON.readTree(get(consulUrl + "/v1/health/service/product-service").body())
                                .size(),
                        "Graceful shutdown removes the live entry; the hard-stopped entry remains"
                                + " critical");
                order.process.destroy();
                assertTrue(order.process.waitFor(10, TimeUnit.SECONDS));
                awaitRegistry(consulUrl, "order-service", 0);
            } finally {
                for (var app : apps) {
                    app.process.destroy();
                    if (!app.process.waitFor(5, TimeUnit.SECONDS)) {
                        app.process.destroyForcibly();
                    }
                }
                Files.writeString(Path.of("target", "consul.log"), consul.getLogs());
            }
        }
    }

    private static GenericContainer<?> postgres() {
        return new GenericContainer<>("postgres:18.6")
                .withExposedPorts(5432)
                .withEnv("POSTGRES_DB", "workshop")
                .withEnv("POSTGRES_USER", "quarkus")
                .withEnv("POSTGRES_PASSWORD", "quarkus")
                .waitingFor(Wait.forListeningPort());
    }

    private static String advertisedHost() throws Exception {
        // Choose a host interface reachable from the Consul container; no datagram is sent.
        try (var socket = new DatagramSocket()) {
            socket.connect(InetAddress.getByName("1.1.1.1"), 53);
            return socket.getLocalAddress().getHostAddress();
        }
    }

    private static App launch(
            String module,
            String id,
            GenericContainer<?> db,
            boolean initialize,
            String advertised,
            GenericContainer<?> consul,
            KafkaContainer kafka,
            GenericContainer<?> rabbit)
            throws Exception {
        int port;
        try (var socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        Files.createDirectories(Path.of("target"));
        Path jar =
                Path.of("..", module, "target", "quarkus-app", "quarkus-run.jar")
                        .toAbsolutePath()
                        .normalize();
        var args =
                new ArrayList<>(
                        List.of(
                                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                "-Dquarkus.profile=prod,discovery",
                                "-Dtraining.auth.enabled=false",
                                "-Dmp.jwt.verify.publickey.location="
                                        + RegressionSecurity.publicKeyLocation(),
                                "-Dquarkus.http.port=" + port,
                                "-Dquarkus.http.host=0.0.0.0",
                                "-Dquarkus.datasource.jdbc.url=jdbc:postgresql://"
                                        + db.getHost()
                                        + ":"
                                        + db.getMappedPort(5432)
                                        + "/workshop",
                                "-Dquarkus.hibernate-orm.schema-management.strategy="
                                        + (initialize ? "drop-and-create" : "none"),
                                "-Dproducts.seed.count=5",
                                "-Dproduct.instance-id=" + id,
                                "-Dservice.registration.enabled=true",
                                "-Dservice.registration.host=" + advertised,
                                "-Dservice.registration.consul-url=http://"
                                        + consul.getHost()
                                        + ":"
                                        + consul.getMappedPort(8500),
                                "-Dkafka.bootstrap.servers=" + kafka.getBootstrapServers(),
                                "-Drabbitmq-host=" + rabbit.getHost(),
                                "-Drabbitmq-port=" + rabbit.getMappedPort(5672),
                                "-Dquarkus.otel.sdk.disabled=true",
                                "-jar",
                                jar.toString()));
        if (module.equals("order-service")) {
            args.add(
                    1,
                    "-Dquarkus.stork.product-service.service-discovery.consul-host="
                            + consul.getHost());
            args.add(
                    1,
                    "-Dquarkus.stork.product-service.service-discovery.consul-port="
                            + consul.getMappedPort(8500));
        }
        var process =
                new ProcessBuilder(args)
                        .redirectErrorStream(true)
                        .redirectOutput(Path.of("target", id + "-discovery.log").toFile())
                        .start();
        return new App(id, port, process);
    }

    private static long productReads(App app) throws Exception {
        return JSON.readTree(get("http://127.0.0.1:" + app.port + "/diagnostics/products").body())
                .path("reads")
                .asLong();
    }

    private static App launchGateway(GenericContainer<?> consul, GenericContainer<?> redis)
            throws Exception {
        int port;
        try (var socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        Path jar =
                Path.of("..", "api-gateway", "target", "quarkus-app", "quarkus-run.jar")
                        .toAbsolutePath()
                        .normalize();
        Process process =
                new ProcessBuilder(
                                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                "-Dtraining.auth.enabled=false",
                                "-Dmp.jwt.verify.publickey.location="
                                        + RegressionSecurity.publicKeyLocation(),
                                "-Dquarkus.http.port=" + port,
                                "-Dquarkus.rest-client.consul-service-discovery.url=http://"
                                        + consul.getHost()
                                        + ":"
                                        + consul.getMappedPort(8500),
                                "-Dquarkus.redis.hosts=redis://"
                                        + redis.getHost()
                                        + ":"
                                        + redis.getMappedPort(6379),
                                "-Dproduct.cache.enabled=true",
                                "-Dquarkus.otel.sdk.disabled=true",
                                "-jar",
                                jar.toString())
                        .redirectErrorStream(true)
                        .redirectOutput(Path.of("target", "gateway-discovery.log").toFile())
                        .start();
        return new App("gateway", port, process);
    }

    private static HttpResponse<String> post(String url, String body) throws Exception {
        return HTTP.send(
                HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> get(String url) throws Exception {
        return HTTP.send(
                HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(3))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void awaitHealthy(App app) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
        while (System.nanoTime() < deadline) {
            if (!app.process.isAlive()) {
                fail(Files.readString(Path.of("target", app.id + "-discovery.log")));
            }
            try {
                if (get("http://127.0.0.1:" + app.port + "/q/health/ready").statusCode() == 200) {
                    return;
                }
            } catch (java.io.IOException ignored) {
            }
            Thread.sleep(100);
        }
        fail(Files.readString(Path.of("target", app.id + "-discovery.log")));
    }

    private static void awaitRegistry(String consul, String service, int expected)
            throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        JsonNode last = null;
        while (System.nanoTime() < deadline) {
            last =
                    JSON.readTree(
                            get(consul + "/v1/health/service/" + service + "?passing=true").body());
            if (last.size() == expected) {
                return;
            }
            Thread.sleep(100);
        }
        fail(
                "Healthy "
                        + service
                        + " count != "
                        + expected
                        + ": "
                        + last
                        + "; checks="
                        + get(consul + "/v1/agent/checks").body());
    }
}
