package pl.sages.payment;

import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonObject;
import jakarta.inject.Inject;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.microprofile.reactive.messaging.Message;
import org.junit.jupiter.api.Test;
import pl.sages.payment.domain.payment.PaymentService;
import pl.sages.payment.infrastructure.messaging.PaymentConsumer;
import pl.sages.payment.support.KafkaTestResource;

@QuarkusTest
@QuarkusTestResource(KafkaTestResource.class)
class PaymentConsumerTest {
    @Inject PaymentConsumer consumer;
    @Inject PaymentService payments;

    @Test
    void acknowledgementRunsAfterCommittedBusinessEffect() {
        long orderId = 1234;
        var ack = new AtomicBoolean();
        var payload =
                new JsonObject()
                        .put("messageId", UUID.randomUUID().toString())
                        .put("schemaVersion", 1)
                        .put("orderId", orderId)
                        .put("totalPrice", "9007199254740993")
                        .put("currency", "PLN")
                        .encode();
        Message<String> message =
                Message.of(
                        payload,
                        () -> {
                            var payment = payments.find(orderId).orElseThrow();
                            assertEquals(9007199254740993L, payment.getAmount());
                            ack.set(true);
                            return CompletableFuture.completedFuture(null);
                        });
        consumer.consume(message).toCompletableFuture().join();
        assertTrue(ack.get());
    }

    @Test
    void invalidEventNacksWithoutCreatingPayment() {
        var nack = new AtomicBoolean();
        var ack = new AtomicBoolean();
        Message<String> message =
                Message.of(
                        "{\"schemaVersion\":2,\"orderId\":9999}",
                        () -> {
                            ack.set(true);
                            return CompletableFuture.completedFuture(null);
                        },
                        failure -> {
                            nack.set(true);
                            return CompletableFuture.completedFuture(null);
                        });
        consumer.consume(message).toCompletableFuture().join();
        assertTrue(nack.get());
        assertFalse(ack.get());
        assertTrue(payments.find(9999).isEmpty());
    }
}
