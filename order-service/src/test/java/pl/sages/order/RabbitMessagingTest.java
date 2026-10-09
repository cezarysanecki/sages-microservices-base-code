package pl.sages.order;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.GetResponse;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonObject;
import jakarta.inject.Inject;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import pl.sages.order.domain.order.OrderId;
import pl.sages.order.domain.order.OrderItemAdded;
import pl.sages.order.domain.order.OrderItemPublisher;
import pl.sages.order.domain.order.Quantity;
import pl.sages.order.infrastructure.messaging.InventoryRabbitConsumer;

@QuarkusTest
class RabbitMessagingTest {
    @Inject OrderItemPublisher publisher;
    @Inject InventoryRabbitConsumer inventory;

    @ConfigProperty(name = "rabbitmq-host")
    String host;

    @ConfigProperty(name = "rabbitmq-port")
    int port;

    @ConfigProperty(name = "test.rabbit.container-id")
    String containerId;

    private Connection connection() throws Exception {
        var factory = new ConnectionFactory();
        factory.setHost(host);
        factory.setPort(port);
        return factory.newConnection();
    }

    private OrderItemAdded event(long productId) {
        return new OrderItemAdded(
                UUID.randomUUID(), new OrderId(1L), productId, new Quantity(2), Instant.now());
    }

    @Test
    void confirmDoesNotRequireConsumerAndAcknowledgementIsSeparate() throws Exception {
        String queue = "confirm-demo-" + UUID.randomUUID();
        try (var connection = connection();
                var channel = connection.createChannel()) {
            channel.exchangeDeclare("order-item-added", "topic", true);
            channel.queueDeclare(queue, true, false, false, Map.of("x-queue-type", "quorum"));
            channel.queueBind(queue, "order-item-added", "item.added");
            var event = event(1001);
            publisher.publish(event);
            assertEquals(0, channel.queueDeclarePassive(queue).getConsumerCount());
            assertEquals(1, channel.queueDeclarePassive(queue).getMessageCount());
            var delivery = channel.basicGet(queue, false);
            assertEquals(
                    event.messageId().toString(),
                    new JsonObject(new String(delivery.getBody())).getString("messageId"));
            assertEquals("item.added", delivery.getEnvelope().getRoutingKey());
            channel.basicAck(delivery.getEnvelope().getDeliveryTag(), false);
            assertEquals(0, channel.queueDeclarePassive(queue).getMessageCount());
            channel.queueDelete(queue);
        }
    }

    @Test
    void permanentFailureIsNotRetriedAndTransientFailureRetriesThreeTimes() throws Exception {
        var permanent = event(999);
        var transientFailure = event(2000);
        publisher.publish(permanent);
        publisher.publish(transientFailure);
        try (var connection = connection();
                var channel = connection.createChannel()) {
            var first = awaitDeadLetter(channel, permanent.messageId().toString());
            var second = awaitDeadLetter(channel, transientFailure.messageId().toString());
            assertEquals(1, inventory.attempts(permanent.messageId().toString()));
            assertEquals(4, inventory.attempts(transientFailure.messageId().toString()));
            assertEquals(
                    "rejected",
                    first.getProps().getHeaders().get("x-first-death-reason").toString());
            assertEquals(
                    "rejected",
                    second.getProps().getHeaders().get("x-first-death-reason").toString());
        }
    }

    @Test
    void unavailableBrokerDoesNotReturnSuccessfulPublication() {
        long orderId =
                given().contentType("application/json")
                        .body(Map.of("customerId", 1))
                        .post("/orders")
                        .then()
                        .statusCode(200)
                        .extract()
                        .as(Long.class);
        var docker = DockerClientFactory.instance().client();
        docker.pauseContainerCmd(containerId).exec();
        try {
            given().contentType("application/json")
                    .body(
                            Map.of(
                                    "productId",
                                    1001,
                                    "quantity",
                                    Map.of("value", 1),
                                    "price",
                                    Map.of("value", "100", "currency", "PLN")))
                    .post("/orders/{id}/items", orderId)
                    .then()
                    .statusCode(503);
            assertEquals(
                    "0",
                    given().get("/orders/{id}", orderId)
                            .then()
                            .statusCode(200)
                            .extract()
                            .path("order.subtotalPrice"));
        } finally {
            docker.unpauseContainerCmd(containerId).exec();
        }
    }

    private GetResponse awaitDeadLetter(Channel channel, String id) throws Exception {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline) {
            var response = channel.basicGet("order-item-added.dlq", true);
            if (response != null
                    && id.equals(
                            new JsonObject(new String(response.getBody()))
                                    .getString("messageId"))) {
                return response;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("DLQ did not contain " + id);
    }
}
