package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;

class SagaIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final List<Process> processes = new ArrayList<>();
    private GenericContainer<?> orderDb;
    private GenericContainer<?> productDb;
    private GenericContainer<?> paymentDb;
    private GenericContainer<?> rabbit;
    private KafkaContainer kafka;
    private int order;
    private int product;
    private int payment;
    private Process orderProcess;

    @Test
    void durableSagaSurvivesEveryCrashPointAndCompensatesOnlyConfirmedEffectsExactlyOnce()
            throws Exception {
        Files.createDirectories(Path.of("target", "saga"));
        try (var od = db();
                var pd = db();
                var pay = db();
                var k = new KafkaContainer("apache/kafka:4.3.1");
                var r =
                        new GenericContainer<>("rabbitmq:4.3.6-management")
                                .withExposedPorts(5672)
                                .waitingFor(
                                        Wait.forLogMessage(".*Server startup complete.*\\n", 1))) {
            orderDb = od;
            productDb = pd;
            paymentDb = pay;
            rabbit = r;
            kafka = k;
            order = port();
            product = port();
            payment = port();
            Startables.deepStart(od, pd, pay, k, r).join();
            try {
                launch("product-service", product, pd, true, List.of());
                launch(
                        "payments-service",
                        payment,
                        pay,
                        true,
                        List.of(
                                "-Dbank.enabled=false",
                                "-Dtraining.saga.reject-customer=43",
                                "-Dquarkus.grpc.server.port=" + port()));
                orderProcess = launchOrder(true, false, "");
                long id = create(42, "9007199254740993", "USD", 2);
                String saga = start(id);
                assertEquals("COMPLETED", terminal(saga).path("state").asText());
                assertEquals(
                        "18014398509481986",
                        scalar(
                                pay,
                                "SELECT amount FROM saga_payment_ledger WHERE saga_id='"
                                        + saga
                                        + "'"));
                assertEquals(
                        "1",
                        scalar(
                                pay,
                                "SELECT charge_count FROM saga_payment_ledger WHERE saga_id='"
                                        + saga
                                        + "'"));
                assertEquals(
                        "0",
                        scalar(
                                pay,
                                "SELECT refund_count FROM saga_payment_ledger WHERE saga_id='"
                                        + saga
                                        + "'"));
                assertEquals(
                        "98",
                        scalar(pd, "SELECT available FROM inventory_stock WHERE product_id=1"));
                assertEquals(
                        "COMPLETED", scalar(od, "SELECT process_state FROM orders WHERE id=" + id));
                assertEquals(
                        400,
                        send(order, "/orders/" + id + "/items", "POST", item(1, 1, "10", "USD"))
                                .statusCode());
                // Concurrent repeated API starts return the same durable identity, even after
                // completion.
                try (var pool = Executors.newFixedThreadPool(6)) {
                    var jobs = new ArrayList<Callable<String>>();
                    for (int i = 0; i < 6; i++) {
                        jobs.add(() -> start(id));
                    }
                    for (var future : pool.invokeAll(jobs)) {
                        assertEquals(saga, future.get());
                    }
                }
                duplicateCommands(saga);
                assertEquals(
                        "98",
                        scalar(pd, "SELECT available FROM inventory_stock WHERE product_id=1"));
                assertEquals(
                        "1",
                        scalar(
                                pay,
                                "SELECT charge_count FROM saga_payment_ledger WHERE saga_id='"
                                        + saga
                                        + "'"));
                long denied = create(43, "50", "PLN", 1);
                String deniedSaga = start(denied);
                var deniedStatus = terminal(deniedSaga);
                assertEquals("COMPENSATED", deniedStatus.path("state").asText());
                assertEquals("PAYMENT_DECLINED", deniedStatus.path("failureCode").asText());
                assertEquals(
                        "98",
                        scalar(pd, "SELECT available FROM inventory_stock WHERE product_id=1"));
                assertEquals(
                        "0",
                        scalar(
                                pay,
                                "SELECT count(*) FROM saga_payment_ledger WHERE saga_id='"
                                        + deniedSaga
                                        + "'"));
                long invalid = create(42, "10", "PLN", 1);
                assertEquals(
                        200,
                        send(
                                        order,
                                        "/orders/" + invalid + "/items",
                                        "POST",
                                        item(999999, 1, "10", "PLN"))
                                .statusCode());
                String invalidSaga = start(invalid);
                assertEquals("COMPENSATED", terminal(invalidSaga).path("state").asText());
                assertEquals(
                        "0",
                        scalar(
                                pd,
                                "SELECT count(*) FROM inventory_reservation WHERE saga_id='"
                                        + invalidSaga
                                        + "'"));
                assertEquals(
                        "98",
                        scalar(pd, "SELECT available FROM inventory_stock WHERE product_id=1"));
                var evidence =
                        new StringBuilder(
                                "PASS: exact USD >2^53; repeated/concurrent POST; atomic"
                                    + " whole-inventory rejection; declined charge releases without"
                                    + " refund\n");
                for (String point :
                        List.of(
                                "after-start",
                                "after-reserve",
                                "after-charge",
                                "before-release",
                                "after-refund",
                                "after-release")) {
                    stop(orderProcess);
                    boolean compensate =
                            List.of("before-release", "after-refund", "after-release")
                                    .contains(point);
                    orderProcess = launchOrder(false, compensate, point);
                    long stock =
                            Long.parseLong(
                                    scalar(
                                            pd,
                                            "SELECT available FROM inventory_stock WHERE"
                                                    + " product_id=1"));
                    String before =
                            scalar(
                                    pay,
                                    "SELECT balance FROM saga_payment_account WHERE"
                                            + " account_id='42:PLN'");
                    long next = create(42, "50", "PLN", 1);
                    // A failpoint can halt the JVM before the HTTP response has finished; read the
                    // committed identity from its DB.
                    try {
                        start(next);
                    } catch (java.io.IOException stopped) {
                    }
                    Path marker = Path.of("target", "saga", point + ".json");
                    await(() -> Files.exists(marker), Duration.ofSeconds(15));
                    assertTrue(orderProcess.waitFor(5, TimeUnit.SECONDS));
                    assertEquals(86, orderProcess.exitValue());
                    var message = JSON.readTree(Files.readString(marker));
                    String current = message.path("sagaId").asText();
                    assertEquals(
                            Long.toString(next),
                            scalar(
                                    od,
                                    "SELECT order_id FROM order_saga WHERE id='" + current + "'"));
                    orderProcess = launchOrder(false, compensate, "");
                    var result = terminal(current);
                    assertEquals(
                            compensate ? "COMPENSATED" : "COMPLETED",
                            result.path("state").asText(),
                            point);
                    assertEquals(
                            stock - (compensate ? 0 : 1),
                            Long.parseLong(
                                    scalar(
                                            pd,
                                            "SELECT available FROM inventory_stock WHERE"
                                                    + " product_id=1")),
                            point);
                    assertEquals(
                            "1",
                            scalar(
                                    pay,
                                    "SELECT charge_count FROM saga_payment_ledger WHERE saga_id='"
                                            + current
                                            + "'"));
                    assertEquals(
                            compensate ? "1" : "0",
                            scalar(
                                    pay,
                                    "SELECT refund_count FROM saga_payment_ledger WHERE saga_id='"
                                            + current
                                            + "'"));
                    if (compensate) {
                        assertEquals(
                                before.isEmpty() ? Long.toString(Long.MAX_VALUE) : before,
                                scalar(
                                        pay,
                                        "SELECT balance FROM saga_payment_account WHERE"
                                                + " account_id='42:PLN'"));
                        var states = new ArrayList<String>();
                        result.path("history").forEach(state -> states.add(state.asText()));
                        assertTrue(
                                states.indexOf("REFUNDING_PAYMENT")
                                        < states.indexOf("RELEASING_INVENTORY"));
                    }
                    duplicateCommands(current);
                    assertEquals(
                            stock - (compensate ? 0 : 1),
                            Long.parseLong(
                                    scalar(
                                            pd,
                                            "SELECT available FROM inventory_stock WHERE"
                                                    + " product_id=1")));
                    assertEquals(
                            compensate ? "1" : "0",
                            scalar(
                                    pay,
                                    "SELECT refund_count FROM saga_payment_ledger WHERE saga_id='"
                                            + current
                                            + "'"));
                    evidence.append(point)
                            .append(" -> ")
                            .append(result.path("state").asText())
                            .append("; single effects\n");
                }
                // Unknown compensation outcome must not claim success or release inventory
                // prematurely.
                stop(orderProcess);
                orderProcess = launchOrder(false, true, "");
                var paymentProcess =
                        processes.stream()
                                .filter(p -> p != orderProcess && p.isAlive())
                                .toList()
                                .getLast(); // last live non-Order is Payment
                stop(paymentProcess);
                launch(
                        "payments-service",
                        payment,
                        pay,
                        false,
                        List.of(
                                "-Dbank.enabled=false",
                                "-Dtraining.saga.reject-customer=43",
                                "-Dtraining.saga.refund-unavailable=true",
                                "-Dquarkus.grpc.server.port=" + port()));
                long stock =
                        Long.parseLong(
                                scalar(
                                        pd,
                                        "SELECT available FROM inventory_stock WHERE"
                                                + " product_id=1"));
                String manual = start(create(42, "50", "PLN", 1));
                var manualStatus = terminal(manual);
                assertEquals("MANUAL_INTERVENTION", manualStatus.path("state").asText());
                assertTrue(manualStatus.path("failureCode").asText().startsWith("REFUND_"));
                assertEquals(
                        stock - 1,
                        Long.parseLong(
                                scalar(
                                        pd,
                                        "SELECT available FROM inventory_stock WHERE"
                                                + " product_id=1")));
                assertEquals(
                        "0",
                        scalar(
                                pay,
                                "SELECT refund_count FROM saga_payment_ledger WHERE saga_id='"
                                        + manual
                                        + "'"));
                assertEquals(
                        "1",
                        scalar(
                                od,
                                "SELECT count(*) FROM saga_command_outbox WHERE saga_id='"
                                        + manual
                                        + "' AND status='EXHAUSTED'"));
                evidence.append(
                        "refund outage -> MANUAL_INTERVENTION; unconfirmed refund never releases"
                                + " inventory\n");
                long simpleStock =
                        Long.parseLong(
                                scalar(
                                        pd,
                                        "SELECT available FROM inventory_stock WHERE"
                                                + " product_id=1"));
                long simpleRejected = create(43, "100", "PLN", 1);
                var compensated =
                        send(order, "/orders/" + simpleRejected + "/simple-process", "POST", "{}");
                assertEquals(200, compensated.statusCode());
                assertEquals(
                        "COMPENSATED", JSON.readTree(compensated.body()).path("state").asText());
                assertEquals(
                        simpleStock,
                        Long.parseLong(
                                scalar(
                                        pd,
                                        "SELECT available FROM inventory_stock WHERE"
                                                + " product_id=1")));
                long simpleOrder = create(42, "100", "PLN", 1);
                var completed =
                        send(order, "/orders/" + simpleOrder + "/simple-process", "POST", "{}");
                assertEquals(200, completed.statusCode());
                var firstSimple = JSON.readTree(completed.body());
                assertEquals("COMPLETED", firstSimple.path("state").asText());
                var repeated =
                        send(order, "/orders/" + simpleOrder + "/simple-process", "POST", "{}");
                assertEquals(
                        firstSimple.path("sagaId"), JSON.readTree(repeated.body()).path("sagaId"));
                assertEquals(
                        simpleStock - 1,
                        Long.parseLong(
                                scalar(
                                        pd,
                                        "SELECT available FROM inventory_stock WHERE"
                                                + " product_id=1")));
                evidence.append(
                        "simple saga: completion, declined payment compensation and idempotent"
                                + " restart verified\n");
                Files.writeString(Path.of("target", "saga", "evidence.txt"), evidence);
            } finally {
                for (var process : processes) {
                    stop(process);
                }
            }
        }
    }

    private Process launchOrder(boolean initialize, boolean compensate, String failpoint)
            throws Exception {
        var settings =
                new ArrayList<>(
                        List.of(
                                "-Dtraining.saga.enabled=true",
                                "-Dtraining.saga.product-url=" + base(product),
                                "-Dtraining.saga.payment-url=" + base(payment),
                                "-Dtraining.saga.reject-completion=" + compensate,
                                "-Dtraining.saga.lease-ms=1000",
                                "-Dtraining.saga.max-attempts=3"));
        if (!failpoint.isEmpty()) {
            Path marker = Path.of("target", "saga", failpoint + ".json").toAbsolutePath();
            Files.deleteIfExists(marker);
            settings.add("-Dtraining.saga.lab-failpoints=true");
            settings.add("-Dtraining.saga.failpoint=" + failpoint);
            settings.add("-Dtraining.saga.failpoint-file=" + marker);
        }
        return launch("order-service", order, orderDb, initialize, settings);
    }

    private Process launch(
            String module, int port, GenericContainer<?> db, boolean initialize, List<String> extra)
            throws Exception {
        var args =
                new ArrayList<>(
                        List.of(
                                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                "-Dtraining.auth.enabled=false",
                                "-Dmp.jwt.verify.publickey.location="
                                        + RegressionSecurity.publicKeyLocation(),
                                "-Dquarkus.http.port=" + port,
                                "-Dproducts.seed.count=5",
                                "-Dquarkus.datasource.jdbc.url=" + jdbc(db),
                                "-Dquarkus.hibernate-orm.schema-management.strategy="
                                        + (initialize ? "drop-and-create" : "none"),
                                "-Dkafka.bootstrap.servers=" + kafka.getBootstrapServers(),
                                "-Drabbitmq-host=" + rabbit.getHost(),
                                "-Drabbitmq-port=" + rabbit.getMappedPort(5672)));
        args.addAll(extra);
        args.add("-Dquarkus.otel.sdk.disabled=true");
        args.add("-jar");
        args.add(
                Path.of("..", module, "target", "quarkus-app", "quarkus-run.jar")
                        .toAbsolutePath()
                        .toString());
        var process =
                new ProcessBuilder(args)
                        .redirectErrorStream(true)
                        .redirectOutput(
                                Path.of("target", "saga", module + "-" + processes.size() + ".log")
                                        .toFile())
                        .start();
        processes.add(process);
        await(
                () -> {
                    assertTrue(process.isAlive(), "Inspect target/saga logs");
                    try {
                        return send(port, "/q/health/ready", "GET", null).statusCode() == 200;
                    } catch (java.io.IOException notStarted) {
                        return false;
                    }
                },
                Duration.ofSeconds(40));
        return process;
    }

    private long create(long customer, String price, String currency, int quantity)
            throws Exception {
        var response = send(order, "/orders", "POST", "{\"customerId\":" + customer + "}");
        assertEquals(200, response.statusCode(), response.body());
        long id = JSON.readTree(response.body()).asLong();
        var added =
                send(order, "/orders/" + id + "/items", "POST", item(1, quantity, price, currency));
        assertEquals(200, added.statusCode(), added.body());
        return id;
    }

    private static String item(long product, int quantity, String price, String currency) {
        return "{\"productId\":"
                + product
                + ",\"quantity\":{\"value\":"
                + quantity
                + "},\"price\":{\"value\":\""
                + price
                + "\",\"currency\":\""
                + currency
                + "\"}}";
    }

    private String start(long id) throws Exception {
        var response = send(order, "/orders/" + id + "/process", "POST", "");
        assertEquals(202, response.statusCode(), response.body());
        assertTrue(
                response.headers()
                        .firstValue("Location")
                        .orElseThrow()
                        .contains("order-processes/"));
        return JSON.readTree(response.body()).path("sagaId").asText();
    }

    private JsonNode terminal(String id) throws Exception {
        final JsonNode[] result = {null};
        await(
                () -> {
                    var response = send(order, "/order-processes/" + id, "GET", null);
                    assertEquals(200, response.statusCode(), response.body());
                    result[0] = JSON.readTree(response.body());
                    return List.of("COMPLETED", "COMPENSATED", "MANUAL_INTERVENTION")
                            .contains(result[0].path("state").asText());
                },
                Duration.ofSeconds(20));
        return result[0];
    }

    private void duplicateCommands(String saga) throws Exception {
        try (var connection = DriverManager.getConnection(jdbc(orderDb), "quarkus", "quarkus");
                var sql = connection.createStatement();
                var rows =
                        sql.executeQuery(
                                "SELECT action,payload FROM saga_command_outbox WHERE saga_id='"
                                        + saga
                                        + "' AND status='CONFIRMED'")) {
            while (rows.next()) {
                String action = rows.getString(1);
                ObjectNode command = (ObjectNode) JSON.readTree(rows.getString(2));
                command.put("messageId", UUID.randomUUID().toString());
                int target = List.of("reserve", "release").contains(action) ? product : payment;
                var response = send(target, "/saga/commands", "POST", command.toString());
                assertEquals(202, response.statusCode(), response.body());
                command.put("amount", "999");
                assertEquals(
                        400,
                        send(target, "/saga/commands", "POST", command.toString()).statusCode());
            }
        }
    }

    private static String scalar(GenericContainer<?> db, String query) throws Exception {
        try (var connection = DriverManager.getConnection(jdbc(db), "quarkus", "quarkus");
                var sql = connection.createStatement();
                var rows = sql.executeQuery(query)) {
            return rows.next() ? rows.getString(1) : "";
        }
    }

    private static String jdbc(GenericContainer<?> db) {
        return "jdbc:postgresql://" + db.getHost() + ":" + db.getMappedPort(5432) + "/workshop";
    }

    private static GenericContainer<?> db() {
        return new GenericContainer<>("postgres:18.6")
                .withExposedPorts(5432)
                .withEnv("POSTGRES_DB", "workshop")
                .withEnv("POSTGRES_USER", "quarkus")
                .withEnv("POSTGRES_PASSWORD", "quarkus");
    }

    private static int port() throws Exception {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static String base(int port) {
        return "http://127.0.0.1:" + port;
    }

    private static HttpResponse<String> send(int port, String path, String method, String body)
            throws Exception {
        var request =
                HttpRequest.newBuilder(URI.create(base(port) + path))
                        .timeout(Duration.ofSeconds(5));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return HTTP.send(
                request.method(
                                method,
                                body == null
                                        ? HttpRequest.BodyPublishers.noBody()
                                        : HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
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

    private static void await(Callable<Boolean> condition, Duration timeout) throws Exception {
        long until = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < until) {
            if (condition.call()) {
                return;
            }
            Thread.sleep(100);
        }
        fail("Condition not reached within " + timeout);
    }
}
