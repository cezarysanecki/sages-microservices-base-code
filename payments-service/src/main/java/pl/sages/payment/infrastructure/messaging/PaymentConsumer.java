package pl.sages.payment.infrastructure.messaging;

import io.smallrye.reactive.messaging.annotations.Blocking;
import io.smallrye.reactive.messaging.kafka.api.IncomingKafkaRecordMetadata;
import io.vertx.core.json.JsonObject;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;
import pl.sages.payment.domain.payment.PaymentService;

@ApplicationScoped
public class PaymentConsumer {
    private final PaymentService payments;
    private final ConsumptionLog consumption;

    @Inject
    public PaymentConsumer(PaymentService payments, ConsumptionLog consumption) {
        this.payments = payments;
        this.consumption = consumption;
    }

    @Incoming("orders-placed-in")
    @Blocking
    public CompletionStage<Void> consume(Message<String> message) {
        try {
            var event = new JsonObject(message.getPayload());
            if (event.getInteger("schemaVersion", 0) != 1) {
                throw new IllegalArgumentException("Unknown schema version");
            }
            payments.register(
                    UUID.fromString(event.getString("messageId")),
                    event.getLong("orderId"),
                    Long.parseLong(event.getString("totalPrice")),
                    event.getString("currency"));
            message.getMetadata(IncomingKafkaRecordMetadata.class)
                    .ifPresent(
                            metadata ->
                                    consumption.record(
                                            event.getString("messageId"),
                                            String.valueOf(metadata.getKey()),
                                            metadata.getPartition(),
                                            metadata.getOffset()));
            // The CDI transactional method returned only after its local commit.
            return message.ack();
        } catch (RuntimeException failure) {
            return message.nack(failure);
        }
    }
}
