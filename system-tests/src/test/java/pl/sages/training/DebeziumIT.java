package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;

class DebeziumIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    @Test
    void realWalPublishesSnapshotAndCommittedChangesButNotRollback() throws Exception {
        try (Network network = Network.newNetwork();
                GenericContainer<?> db =
                        new GenericContainer<>("postgres:18.6")
                                .withNetwork(network)
                                .withNetworkAliases("order-db")
                                .withEnv("POSTGRES_DB", "orderdb")
                                .withEnv("POSTGRES_USER", "quarkus")
                                .withEnv("POSTGRES_PASSWORD", "quarkus")
                                .withCommand(
                                        "postgres",
                                        "-c",
                                        "wal_level=logical",
                                        "-c",
                                        "max_replication_slots=4",
                                        "-c",
                                        "max_wal_senders=4")
                                .withExposedPorts(5432)
                                .waitingFor(Wait.forListeningPort());
                KafkaContainer kafka =
                        new KafkaContainer("apache/kafka:4.3.1")
                                .withNetwork(network)
                                .withListener("kafka:19092");
                GenericContainer<?> connect =
                        new GenericContainer<>("quay.io/debezium/connect:3.7.0.Final")
                                .withNetwork(network)
                                .withEnv("BOOTSTRAP_SERVERS", "kafka:19092")
                                .withEnv("GROUP_ID", "cdc-integration")
                                .withEnv("CONFIG_STORAGE_TOPIC", "cdc-config")
                                .withEnv("OFFSET_STORAGE_TOPIC", "cdc-offset")
                                .withEnv("STATUS_STORAGE_TOPIC", "cdc-status")
                                .withEnv("CONFIG_STORAGE_REPLICATION_FACTOR", "1")
                                .withEnv("OFFSET_STORAGE_REPLICATION_FACTOR", "1")
                                .withEnv("STATUS_STORAGE_REPLICATION_FACTOR", "1")
                                .withEnv(
                                        "KEY_CONVERTER",
                                        "org.apache.kafka.connect.json.JsonConverter")
                                .withEnv(
                                        "VALUE_CONVERTER",
                                        "org.apache.kafka.connect.json.JsonConverter")
                                .withEnv("KEY_CONVERTER_SCHEMAS_ENABLE", "false")
                                .withEnv("VALUE_CONVERTER_SCHEMAS_ENABLE", "false")
                                .withEnv("OFFSET_FLUSH_INTERVAL_MS", "1000")
                                .withExposedPorts(8083)
                                .waitingFor(
                                        Wait.forHttp("/connectors")
                                                .forStatusCode(200)
                                                .withStartupTimeout(Duration.ofMinutes(2)))) {
            Startables.deepStart(db, kafka).join();
            String jdbc =
                    "jdbc:postgresql://" + db.getHost() + ":" + db.getMappedPort(5432) + "/orderdb";
            try (var connection = DriverManager.getConnection(jdbc, "quarkus", "quarkus");
                    var sql = connection.createStatement()) {
                // Minimal WAL fixture uses the same source table names and identity policy as
                // Order.
                sql.execute(
                        "create table orders(id bigint primary key, customer_id bigint not null)");
                sql.execute(
                        "create table order_items(id bigint primary key, order_id bigint references"
                                + " orders(id), price bigint)");
                sql.execute("alter table orders replica identity full");
                sql.execute("alter table order_items replica identity full");
                sql.execute("insert into orders values (1,100)");
                connect.start();
                String base = "http://" + connect.getHost() + ":" + connect.getMappedPort(8083);
                JsonNode registration =
                        JSON.readTree(
                                Files.readString(
                                        Path.of(
                                                "..",
                                                "config",
                                                "debezium",
                                                "order-connector.json")));
                assertEquals(
                        201,
                        request(base, "/connectors", "POST", JSON.writeValueAsString(registration))
                                .statusCode());
                awaitRunning(base);
                try (var consumer =
                        new KafkaConsumer<String, String>(
                                Map.of(
                                        "bootstrap.servers",
                                        kafka.getBootstrapServers(),
                                        "group.id",
                                        "cdc-test-" + UUID.randomUUID(),
                                        "auto.offset.reset",
                                        "earliest",
                                        "enable.auto.commit",
                                        "false",
                                        "key.deserializer",
                                        StringDeserializer.class.getName(),
                                        "value.deserializer",
                                        StringDeserializer.class.getName()))) {
                    consumer.subscribe(
                            List.of("orderdb.public.orders", "orderdb.public.order_items"));
                    var snapshot = next(consumer, "orderdb.public.orders", 1, "r");
                    assertEquals(100, snapshot.body.path("after").path("customer_id").asLong());
                    sql.execute("insert into orders values (2,200)");
                    var inserted = next(consumer, "orderdb.public.orders", 2, "c");
                    assertTrue(inserted.body.path("before").isNull());
                    assertEquals(200, inserted.body.path("after").path("customer_id").asLong());
                    sql.execute("update orders set customer_id=201 where id=2");
                    var updated = next(consumer, "orderdb.public.orders", 2, "u");
                    assertEquals(200, updated.body.path("before").path("customer_id").asLong());
                    assertEquals(201, updated.body.path("after").path("customer_id").asLong());
                    assertTrue(updated.offset > inserted.offset);
                    assertEquals(inserted.partition, updated.partition);
                    sql.execute("insert into order_items values (20,2,9007199254740993)");
                    assertEquals(
                            9007199254740993L,
                            next(consumer, "orderdb.public.order_items", 20, "c")
                                    .body
                                    .path("after")
                                    .path("price")
                                    .asLong());
                    connection.setAutoCommit(false);
                    sql.execute("update orders set customer_id=999 where id=2");
                    connection.rollback();
                    connection.setAutoCommit(true);
                    // A committed marker after the rollback proves the WAL reader crossed that
                    // transaction.
                    sql.execute("update orders set customer_id=202 where id=2");
                    var marker = next(consumer, "orderdb.public.orders", 2, "u");
                    assertEquals(201, marker.body.path("before").path("customer_id").asLong());
                    assertEquals(202, marker.body.path("after").path("customer_id").asLong());
                    sql.execute("delete from order_items where id=20");
                    assertTrue(
                            next(consumer, "orderdb.public.order_items", 20, "d")
                                    .body
                                    .path("after")
                                    .isNull());
                    sql.execute("delete from orders where id=2");
                    var deleted = next(consumer, "orderdb.public.orders", 2, "d");
                    assertEquals(202, deleted.body.path("before").path("customer_id").asLong());
                    assertTrue(deleted.body.path("after").isNull());
                    assertEquals(inserted.partition, deleted.partition);
                    assertTrue(deleted.offset > marker.offset);
                    // Pause connector, change source, resume without recreating offsets or taking a
                    // new snapshot.
                    assertEquals(
                            202,
                            request(base, "/connectors/order-cdc/pause", "PUT", "").statusCode());
                    awaitState(base, "PAUSED");
                    sql.execute("update orders set customer_id=101 where id=1");
                    assertEquals(
                            202,
                            request(base, "/connectors/order-cdc/resume", "PUT", "").statusCode());
                    awaitRunning(base);
                    var resumed = next(consumer, "orderdb.public.orders", 1, "u");
                    assertEquals(101, resumed.body.path("after").path("customer_id").asLong());
                    Files.createDirectories(Path.of("target"));
                    Files.writeString(
                            Path.of("target", "cdc-evidence.json"),
                            JSON.writerWithDefaultPrettyPrinter()
                                    .writeValueAsString(
                                            List.of(
                                                    snapshot, inserted, updated, marker, deleted,
                                                    resumed)));
                }
            } finally {
                Files.createDirectories(Path.of("target"));
                Files.writeString(Path.of("target", "debezium.log"), connect.getLogs());
            }
        }
    }

    private record Evidence(
            String topic, int partition, long offset, JsonNode key, JsonNode body) {}

    private static Evidence next(
            KafkaConsumer<String, String> consumer, String topic, long id, String op)
            throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        while (System.nanoTime() < deadline) {
            for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(200))) {
                if (record.value() == null) {
                    continue;
                } // delete tombstone is separate from the d envelope
                JsonNode key = JSON.readTree(record.key());
                JsonNode body = JSON.readTree(record.value());
                assertNotEquals(
                        999,
                        body.path("after").path("customer_id").asLong(),
                        "Rolled-back change must never enter CDC");
                if (record.topic().equals(topic) && key.path("id").asLong() == id) {
                    assertEquals(op, body.path("op").asText(), body.toString());
                    assertTrue(body.path("source").path("lsn").isNumber());
                    return new Evidence(
                            record.topic(), record.partition(), record.offset(), key, body);
                }
            }
        }
        fail("Missing CDC event: " + topic + " id=" + id + " op=" + op);
        return null;
    }

    private static HttpResponse<String> request(
            String base, String path, String method, String body) throws Exception {
        return HTTP.send(
                HttpRequest.newBuilder(URI.create(base + path))
                        .timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void awaitRunning(String base) throws Exception {
        awaitState(base, "RUNNING");
    }

    private static void awaitState(String base, String state) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        JsonNode last = null;
        while (System.nanoTime() < deadline) {
            last = JSON.readTree(request(base, "/connectors/order-cdc/status", "GET", "").body());
            if (last.path("connector").path("state").asText().equals(state)
                    && !last.path("tasks").isEmpty()
                    && last.path("tasks").findValuesAsText("state").stream()
                            .allMatch(state::equals)) {
                return;
            }
            if (last.toString().contains("FAILED")) {
                fail(last.toPrettyString());
            }
            Thread.sleep(100);
        }
        fail("Connector not " + state + ": " + last);
    }
}
