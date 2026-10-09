package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;

class SystemWorkflowIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private static final List<Process> processes = new ArrayList<>();
    private static final GenericContainer<?> orderDb = postgres();
    private static final GenericContainer<?> paymentDb = postgres();
    private static final KafkaContainer kafka = new KafkaContainer("apache/kafka:4.3.1");
    private static final GenericContainer<?> rabbit =
            new GenericContainer<>("rabbitmq:4.3.6-management")
                    .withExposedPorts(5672)
                    .waitingFor(Wait.forLogMessage(".*Server startup complete.*\\n", 1));
    private static int orderPort;
    private static int paymentPort;
    private static int bankPort;
    private static Process currentOrder;

    private static GenericContainer<?> postgres() {
        return new GenericContainer<>("postgres:18.6")
                .withEnv("POSTGRES_DB", "workshop")
                .withEnv("POSTGRES_USER", "quarkus")
                .withEnv("POSTGRES_PASSWORD", "quarkus")
                .withExposedPorts(5432)
                .waitingFor(Wait.forListeningPort());
    }

    private static String jdbc(GenericContainer<?> db) {
        return "jdbc:postgresql://" + db.getHost() + ":" + db.getMappedPort(5432) + "/workshop";
    }

    private static int freePort() throws Exception {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    @BeforeAll
    static void start() throws Exception {
        Startables.deepStart(orderDb, paymentDb, kafka, rabbit).join();
        orderPort = freePort();
        paymentPort = freePort();
        bankPort = freePort();
        Path bankSource = Path.of("..", "fixtures", "BankStub.java").toAbsolutePath().normalize();
        Files.createDirectories(Path.of("target"));
        processes.add(
                new ProcessBuilder(
                                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                bankSource.toString(),
                                Integer.toString(bankPort))
                        .redirectErrorStream(true)
                        .redirectOutput(Path.of("target", "bank-stub.log").toFile())
                        .start());
        awaitStatus(bankPort, "/effects", 200, Duration.ofSeconds(20));
        launch("order-service", orderPort, orderDb);
        launch("payments-service", paymentPort, paymentDb);
        awaitStatus(orderPort, "/orders/9223372036854775807", 404, Duration.ofSeconds(60));
        awaitStatus(
                paymentPort, "/payments/order/9223372036854775807", 404, Duration.ofSeconds(60));
    }

    private static void launch(String module, int port, GenericContainer<?> db) throws Exception {
        launch(module, port, db, true, false);
    }

    private static void launch(
            String module, int port, GenericContainer<?> db, boolean initialize, boolean projection)
            throws Exception {
        Path jar =
                Path.of("..", module, "target", "quarkus-app", "quarkus-run.jar")
                        .toAbsolutePath()
                        .normalize();
        assertTrue(
                Files.isRegularFile(jar),
                "Run Maven verify from repository root first: missing " + jar);
        Path log = Path.of("target", module + ".log");
        Files.createDirectories(log.getParent());
        List<String> args =
                new ArrayList<>(
                        List.of(
                                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                "-Dtraining.auth.enabled=false",
                                "-Dmp.jwt.verify.publickey.location="
                                        + RegressionSecurity.publicKeyLocation(),
                                "-Dquarkus.http.port=" + port,
                                "-Dquarkus.http.host=127.0.0.1",
                                "-Dquarkus.hibernate-orm.schema-management.strategy="
                                        + (initialize ? "drop-and-create" : "none"),
                                "-Dorder.projection.enabled=" + projection,
                                "-Dbank.base-url=http://127.0.0.1:" + bankPort,
                                "-Dbank.enabled=true",
                                "-Dquarkus.datasource.jdbc.url=" + jdbc(db),
                                "-Dkafka.bootstrap.servers=" + kafka.getBootstrapServers(),
                                "-Dquarkus.grpc.clients.PaymentService.host=localhost",
                                "-Dquarkus.grpc.clients.PaymentService.port=" + paymentPort,
                                "-Drabbitmq-host=" + rabbit.getHost(),
                                "-Drabbitmq-port=" + rabbit.getMappedPort(5672),
                                "-Dquarkus.otel.sdk.disabled=true",
                                "-jar",
                                jar.toString()));
        Process process =
                new ProcessBuilder(args)
                        .redirectErrorStream(true)
                        .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()))
                        .start();
        processes.add(process);
        if (module.equals("order-service")) {
            currentOrder = process;
        }
    }

    @AfterAll
    static void stop() throws Exception {
        for (var process : processes) {
            process.destroy();
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        }
        rabbit.stop();
        kafka.stop();
        paymentDb.stop();
        orderDb.stop();
    }

    @Test
    void realServicesCompleteWorkflowAndRecoverPendingOutboxAfterKafkaOutage() throws Exception {
        long healthy = createAndFillOrder();
        assertEquals(200, post(orderPort, "/orders/" + healthy + "/place", null).statusCode());
        var healthyPayment =
                awaitStatus(paymentPort, "/payments/order/" + healthy, 200, Duration.ofSeconds(30));
        assertEquals("1200", JSON.readTree(healthyPayment.body()).path("amount").asText());
        var docker = DockerClientFactory.instance().client();
        docker.pauseContainerCmd(kafka.getContainerId()).exec();
        long interrupted;
        try {
            interrupted = createAndFillOrder();
            assertEquals(
                    200, post(orderPort, "/orders/" + interrupted + "/place", null).statusCode());
            assertEquals(
                    200, post(orderPort, "/orders/" + interrupted + "/place", null).statusCode());
            assertEquals(404, get(paymentPort, "/payments/order/" + interrupted).statusCode());
            try (var connection = DriverManager.getConnection(jdbc(orderDb), "quarkus", "quarkus");
                    var statement =
                            connection.prepareStatement(
                                    "select count(*) from outbox_message where aggregate_id=? and"
                                            + " topic='orders-placed' and status='PENDING'")) {
                statement.setLong(1, interrupted);
                try (var rs = statement.executeQuery()) {
                    rs.next();
                    assertEquals(1, rs.getInt(1));
                }
            }
            Thread.sleep(6000); // force a publication attempt while broker is unavailable
        } finally {
            docker.unpauseContainerCmd(kafka.getContainerId()).exec();
        }
        var payment =
                awaitStatus(
                        paymentPort, "/payments/order/" + interrupted, 200, Duration.ofSeconds(40));
        JsonNode body = JSON.readTree(payment.body());
        assertEquals(interrupted, body.path("orderId").asLong());
        assertEquals("1200", body.path("amount").asText());
        try (var connection = DriverManager.getConnection(jdbc(paymentDb), "quarkus", "quarkus");
                var statement =
                        connection.prepareStatement(
                                "select count(*) from payment where order_id=?")) {
            statement.setLong(1, interrupted);
            try (var rs = statement.executeQuery()) {
                rs.next();
                assertEquals(1, rs.getInt(1));
            }
        }
    }

    @Test
    void orderCallsPaymentGrpcServerAndReceivesPersistedFinalStatus() throws Exception {
        long order = createAndFillOrder();
        assertEquals(200, post(orderPort, "/orders/" + order + "/place", null).statusCode());
        awaitStatus(paymentPort, "/payments/order/" + order, 200, Duration.ofSeconds(30));
        var accepted =
                post(
                        orderPort,
                        "/payments",
                        "{\"orderId\":" + order + ",\"amount\":\"1200\",\"currency\":\"PLN\"}");
        assertEquals(202, accepted.statusCode(), accepted.body());
        String id = JSON.readTree(accepted.body()).path("requestId").asText();
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        JsonNode result = null;
        while (System.nanoTime() < deadline) {
            result = JSON.readTree(get(orderPort, "/payments/requests/" + id).body());
            if (result.path("completed").asBoolean()) {
                break;
            }
            Thread.sleep(50);
        }
        assertNotNull(result);
        assertTrue(result.path("completed").asBoolean(), result.toString());
        assertTrue(result.path("failure").isNull(), result.toString());
        var statuses = JSON.convertValue(result.path("statuses"), List.class);
        assertFalse(statuses.isEmpty());
        assertEquals("STATUS_SUCCESS", statuses.getLast());
        assertEquals(
                "SUCCESS",
                JSON.readTree(get(paymentPort, "/payments/order/" + order).body())
                        .path("status")
                        .asText());
    }

    @Test
    void projectionJobsSurviveActualOrderProcessRestart() throws Exception {
        // Each launch below explicitly preserves the schema and existing authoritative data.
        currentOrder.destroy();
        assertTrue(currentOrder.waitFor(10, TimeUnit.SECONDS));
        launch("order-service", orderPort, orderDb, false, false);
        awaitStatus(orderPort, "/orders/9223372036854775807", 404, Duration.ofSeconds(45));
        long id = createAndFillOrder();
        assertEquals(404, get(orderPort, "/order-views/" + id).statusCode());
        JsonNode expected = JSON.readTree(get(orderPort, "/orders/" + id).body());
        try (var connection = DriverManager.getConnection(jdbc(orderDb), "quarkus", "quarkus");
                var statement =
                        connection.prepareStatement(
                                "select count(*) from order_projection_job where order_id=?")) {
            statement.setLong(1, id);
            try (var rows = statement.executeQuery()) {
                rows.next();
                assertEquals(1, rows.getInt(1));
            }
        }
        currentOrder.destroyForcibly();
        assertTrue(currentOrder.waitFor(10, TimeUnit.SECONDS));
        launch("order-service", orderPort, orderDb, false, true);
        var rebuilt = awaitStatus(orderPort, "/order-views/" + id, 200, Duration.ofSeconds(45));
        assertEquals(expected, JSON.readTree(rebuilt.body()));
        assertEquals(expected, JSON.readTree(get(orderPort, "/orders/" + id).body()));
    }

    private static long createAndFillOrder() throws Exception {
        var response = post(orderPort, "/orders", "{\"customerId\":1234}");
        assertEquals(200, response.statusCode(), response.body());
        long id = JSON.readTree(response.body()).asLong();
        response =
                post(
                        orderPort,
                        "/orders/" + id + "/items",
                        "{\"productId\":1001,\"quantity\":{\"value\":2},\"price\":{\"value\":\"600\",\"currency\":\"PLN\"}}");
        assertEquals(200, response.statusCode(), response.body());
        return id;
    }

    private static HttpResponse<String> get(int port, String path) throws Exception {
        return HTTP.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                        .timeout(Duration.ofSeconds(8))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> post(int port, String path, String body) throws Exception {
        return HTTP.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                        .timeout(Duration.ofSeconds(8))
                        .header("Content-Type", "application/json")
                        .POST(
                                body == null
                                        ? HttpRequest.BodyPublishers.noBody()
                                        : HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> awaitStatus(
            int port, String path, int status, Duration timeout) throws Exception {
        long deadline = System.nanoTime() + timeout.toNanos();
        String last = "no response";
        while (System.nanoTime() < deadline) {
            try {
                var response = get(port, path);
                last = response.statusCode() + " " + response.body();
                if (response.statusCode() == status) {
                    return response;
                }
            } catch (java.io.IOException failure) {
                last = failure.toString();
            }
            Thread.sleep(100);
        }
        for (var module : List.of("order-service", "payments-service")) {
            System.err.println(Files.readString(Path.of("target", module + ".log")));
        }
        throw new AssertionError("Expected HTTP " + status + " from " + path + ", last: " + last);
    }
}
