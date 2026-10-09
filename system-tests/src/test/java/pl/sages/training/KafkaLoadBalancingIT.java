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
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;

class KafkaLoadBalancingIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();

    private record Instance(String id, int port, Process process) {}

    @Test
    void partitionsHaveOneOwnerAndMoveAfterAnActualPaymentReplicaStops() throws Exception {
        var instances = new ArrayList<Instance>();
        try (var db =
                        new GenericContainer<>("postgres:18.6")
                                .withExposedPorts(5432)
                                .withEnv("POSTGRES_DB", "paymentdb")
                                .withEnv("POSTGRES_USER", "quarkus")
                                .withEnv("POSTGRES_PASSWORD", "quarkus")
                                .waitingFor(Wait.forListeningPort());
                var kafka = new KafkaContainer("apache/kafka:4.3.1")) {
            Startables.deepStart(db, kafka).join();
            String jdbc =
                    "jdbc:postgresql://"
                            + db.getHost()
                            + ":"
                            + db.getMappedPort(5432)
                            + "/paymentdb";
            try (var admin =
                    Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
                admin.createTopics(List.of(new NewTopic("orders-placed", 2, (short) 1)))
                        .all()
                        .get(10, TimeUnit.SECONDS);
                instances.add(launch(1, true, jdbc, kafka));
                awaitHttp(instances.getFirst());
                instances.add(launch(2, false, jdbc, kafka));
                awaitHttp(instances.get(1));
                awaitMembers(admin, 2);
                var first = publish(kafka, "before");
                var consumed = awaitRecords(instances, first);
                Map<String, JsonNode> owners = assertOwners(consumed);
                assertEquals(
                        2,
                        new HashSet<>(
                                        owners.values().stream()
                                                .map(node -> node.path("partition").asInt())
                                                .toList())
                                .size());
                assertEquals(
                        2,
                        new HashSet<>(
                                        owners.values().stream()
                                                .map(node -> node.path("instance").asText())
                                                .toList())
                                .size());
                instances.add(launch(3, false, jdbc, kafka));
                awaitHttp(instances.get(2));
                awaitMembers(admin, 3);
                var description =
                        admin.describeConsumerGroups(List.of("balance-test"))
                                .all()
                                .get(10, TimeUnit.SECONDS)
                                .get("balance-test");
                assertEquals(
                        1,
                        description.members().stream()
                                .filter(member -> member.assignment().topicPartitions().isEmpty())
                                .count(),
                        "Three members and two partitions must leave one member idle");
                String stoppedId = owners.values().iterator().next().path("instance").asText();
                Instance stopped =
                        instances.stream()
                                .filter(instance -> instance.id.equals(stoppedId))
                                .findFirst()
                                .orElseThrow();
                stopped.process.destroy();
                assertTrue(stopped.process.waitFor(10, TimeUnit.SECONDS));
                awaitMembers(admin, 2);
                var active =
                        instances.stream()
                                .filter(instance -> !instance.id.equals(stoppedId))
                                .toList();
                var afterIds = publish(kafka, "after");
                var after = awaitRecords(active, afterIds);
                var newOwners = assertOwners(after);
                for (String key : owners.keySet()) {
                    assertEquals(
                            owners.get(key).path("partition"),
                            newOwners.get(key).path("partition"));
                    assertNotEquals(stoppedId, newOwners.get(key).path("instance").asText());
                }
                try (var connection = DriverManager.getConnection(jdbc, "quarkus", "quarkus");
                        var sql = connection.createStatement();
                        var rows =
                                sql.executeQuery(
                                        "select count(*) from payment where order_id between 10000"
                                                + " and 10019")) {
                    assertTrue(rows.next());
                    assertEquals(
                            20,
                            rows.getInt(1),
                            "Repeated messages must preserve one payment per order");
                }
                Files.writeString(
                        Path.of("target", "partition-evidence.json"),
                        JSON.writerWithDefaultPrettyPrinter()
                                .writeValueAsString(
                                        Map.of(
                                                "before", consumed, "after", after, "stopped",
                                                stoppedId)));
            } finally {
                for (var instance : instances) {
                    instance.process.destroy();
                    if (!instance.process.waitFor(5, TimeUnit.SECONDS)) {
                        instance.process.destroyForcibly();
                    }
                }
            }
        }
    }

    private static Instance launch(
            int number, boolean initialize, String jdbc, KafkaContainer kafka) throws Exception {
        int port;
        try (var socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        String id = "payment-" + number;
        Files.createDirectories(Path.of("target"));
        Path jar =
                Path.of("..", "payments-service", "target", "quarkus-app", "quarkus-run.jar")
                        .toAbsolutePath()
                        .normalize();
        var args =
                List.of(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-Dtraining.auth.enabled=false",
                        "-Dmp.jwt.verify.publickey.location="
                                + RegressionSecurity.publicKeyLocation(),
                        "-Dquarkus.http.port=" + port,
                        "-Dquarkus.http.host=127.0.0.1",
                        "-Dpayment.instance-id=" + id,
                        "-Dbank.enabled=false",
                        "-Dquarkus.datasource.jdbc.url=" + jdbc,
                        "-Dquarkus.hibernate-orm.schema-management.strategy="
                                + (initialize ? "drop-and-create" : "none"),
                        "-Dkafka.bootstrap.servers=" + kafka.getBootstrapServers(),
                        "-Dmp.messaging.incoming.orders-placed-in.group.id=balance-test",
                        "-Dmp.messaging.incoming.orders-placed-in.client.id=" + id,
                        "-Dmp.messaging.incoming.orders-placed-in.session.timeout.ms=6000",
                        "-Dmp.messaging.incoming.orders-placed-in.heartbeat.interval.ms=2000",
                        "-Dquarkus.otel.sdk.disabled=true",
                        "-jar",
                        jar.toString());
        var process =
                new ProcessBuilder(args)
                        .redirectErrorStream(true)
                        .redirectOutput(Path.of("target", id + "-balance.log").toFile())
                        .start();
        return new Instance(id, port, process);
    }

    private static void awaitHttp(Instance instance) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        while (System.nanoTime() < deadline) {
            if (!instance.process.isAlive()) {
                fail(Files.readString(Path.of("target", instance.id + "-balance.log")));
            }
            try {
                if (read(instance).isArray()) {
                    return;
                }
            } catch (java.io.IOException ignored) {
            }
            Thread.sleep(100);
        }
        fail("Replica did not start: " + instance.id);
    }

    private static void awaitMembers(Admin admin, int count) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        while (System.nanoTime() < deadline) {
            var group =
                    admin.describeConsumerGroups(List.of("balance-test"))
                            .all()
                            .get(5, TimeUnit.SECONDS)
                            .get("balance-test");
            if (group.members().size() == count
                    && group.state().toString().equalsIgnoreCase("stable")) {
                assertEquals(
                        2,
                        group.members().stream()
                                .mapToInt(member -> member.assignment().topicPartitions().size())
                                .sum());
                return;
            }
            Thread.sleep(100);
        }
        fail("Group did not stabilize with " + count + " members");
    }

    private static Set<String> publish(KafkaContainer kafka, String stage) throws Exception {
        var ids = new HashSet<String>();
        try (var producer =
                new KafkaProducer<String, String>(
                        Map.of(
                                "bootstrap.servers",
                                kafka.getBootstrapServers(),
                                "acks",
                                "all",
                                "key.serializer",
                                StringSerializer.class.getName(),
                                "value.serializer",
                                StringSerializer.class.getName()))) {
            for (long id = 10000; id < 10020; id++) {
                for (int repeat = 0; repeat < 3; repeat++) {
                    String messageId = UUID.randomUUID().toString();
                    ids.add(messageId);
                    String payload =
                            JSON.writeValueAsString(
                                    Map.of(
                                            "messageId",
                                            messageId,
                                            "schemaVersion",
                                            1,
                                            "orderId",
                                            id,
                                            "customerId",
                                            1234,
                                            "totalPrice",
                                            "100",
                                            "currency",
                                            "PLN",
                                            "occurredAt",
                                            Instant.now().toString()));
                    producer.send(new ProducerRecord<>("orders-placed", Long.toString(id), payload))
                            .get(10, TimeUnit.SECONDS);
                }
            }
        }
        return ids;
    }

    private static JsonNode read(Instance instance) throws Exception {
        var response =
                HTTP.send(
                        HttpRequest.newBuilder(
                                        URI.create(
                                                "http://127.0.0.1:"
                                                        + instance.port
                                                        + "/diagnostics/kafka"))
                                .timeout(Duration.ofSeconds(3))
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        return JSON.readTree(response.body());
    }

    private static List<JsonNode> awaitRecords(List<Instance> instances, Set<String> expected)
            throws Exception {
        var observed = new HashMap<String, JsonNode>();
        long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        while (System.nanoTime() < deadline) {
            for (var instance : instances) {
                for (var record : read(instance)) {
                    if (expected.contains(record.path("messageId").asText())) {
                        JsonNode previous =
                                observed.putIfAbsent(record.path("messageId").asText(), record);
                        if (previous != null) {
                            assertEquals(
                                    previous.path("instance"),
                                    record.path("instance"),
                                    "Duplicate delivery across owners");
                        }
                    }
                }
            }
            if (observed.size() == expected.size()) {
                return List.copyOf(observed.values());
            }
            Thread.sleep(100);
        }
        fail("Expected " + expected.size() + " consumed records, got " + observed.size());
        return List.of();
    }

    private static Map<String, JsonNode> assertOwners(List<JsonNode> records) {
        var owners = new HashMap<String, JsonNode>();
        for (var record : records) {
            JsonNode previous = owners.putIfAbsent(record.path("key").asText(), record);
            if (previous != null) {
                assertEquals(previous.path("partition"), record.path("partition"));
                assertEquals(previous.path("instance"), record.path("instance"));
            }
        }
        assertEquals(20, owners.size());
        return owners;
    }
}
