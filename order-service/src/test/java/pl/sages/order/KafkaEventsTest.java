package pl.sages.order;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonObject;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;
import pl.sages.order.infrastructure.messaging.OrderEventConsumers;

@QuarkusTest
class KafkaEventsTest {
    @Inject OrderEventConsumers receipts;

    @ConfigProperty(name = "kafka.bootstrap.servers")
    String bootstrap;

    @Test
    void bothIndependentGroupsReceiveAndNewGroupReplaysSameEvent() throws Exception {
        long id =
                given().contentType("application/json")
                        .body(Map.of("customerId", 1234))
                        .post("/orders")
                        .then()
                        .statusCode(200)
                        .extract()
                        .as(Long.class);
        var event = replayOrder(id);
        assertEquals(1, event.getInteger("schemaVersion"));
        assertNotNull(event.getString("occurredAt"));
        String eventId = event.getString("eventId");
        UUID.fromString(eventId);
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline
                && !(receipts.inventoryReceived(eventId) && receipts.billingReceived(eventId))) {
            Thread.sleep(20);
        }
        assertTrue(receipts.inventoryReceived(eventId), "Inventory did not acknowledge event");
        assertTrue(receipts.billingReceived(eventId), "Billing did not acknowledge event");
        assertEquals(
                eventId,
                replayOrder(id).getString("eventId"),
                "New group must replay persisted event");
    }

    private JsonObject replayOrder(long id) {
        Map<String, Object> config =
                Map.of(
                        "bootstrap.servers",
                        bootstrap,
                        "group.id",
                        "replay-" + UUID.randomUUID(),
                        "auto.offset.reset",
                        "earliest",
                        "enable.auto.commit",
                        false,
                        "key.deserializer",
                        "org.apache.kafka.common.serialization.StringDeserializer",
                        "value.deserializer",
                        "org.apache.kafka.common.serialization.StringDeserializer");
        try (var consumer = new KafkaConsumer<String, String>(config)) {
            consumer.subscribe(List.of("orders"));
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (System.nanoTime() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(200))) {
                    JsonObject event = new JsonObject(record.value());
                    if (event.getLong("orderId") == id) {
                        assertEquals(Long.toString(id), record.key());
                        return event;
                    }
                }
            }
        }
        throw new AssertionError("Order " + id + " not found in Kafka");
    }
}
