package pl.sages.order.infrastructure.messaging;

import io.smallrye.reactive.messaging.rabbitmq.IncomingRabbitMQMetadata;
import io.smallrye.reactive.messaging.rabbitmq.RabbitMQRejectMetadata;
import io.vertx.core.json.JsonObject;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;
import org.eclipse.microprofile.reactive.messaging.Metadata;
import pl.sages.order.domain.inventory.InventoryService;

@ApplicationScoped
@Slf4j
public class InventoryRabbitConsumer {
    private final InventoryService inventory;
    private final Map<String, Long> attempts = new ConcurrentHashMap<>();

    @Inject
    public InventoryRabbitConsumer(InventoryService inventory) {
        this.inventory = inventory;
    }

    public long attempts(String messageId) {
        return attempts.getOrDefault(messageId, 0L);
    }

    @Incoming("order-item-added-in")
    CompletionStage<Void> consume(Message<JsonObject> message) {
        JsonObject event = message.getPayload();
        try {
            Long productId = event.getLong("productId");
            if (productId == null) {
                throw new IllegalArgumentException("Missing product id");
            }
            var metadata = message.getMetadata(IncomingRabbitMQMetadata.class);
            Map<String, Object> headers =
                    metadata.map(IncomingRabbitMQMetadata::getHeaders).orElse(Map.of());
            Number acquired = (Number) headers.get("x-acquired-count");
            long attempt = acquired == null ? 1 : acquired.longValue() + 1;
            attempts.put(event.getString("messageId"), attempt);
            log.info(
                    "Inventory messageId={} productId={} attempt={}",
                    event.getString("messageId"),
                    productId,
                    attempt);
            if (productId < 1000) {
                return reject(message, false);
            }
            if (productId == 2000) {
                boolean redelivered =
                        metadata.map(IncomingRabbitMQMetadata::isRedeliver).orElse(false);
                boolean retry = attempt < 4 && (!redelivered || acquired != null);
                if (!retry) {
                    log.warn(
                            "Retry exhausted: messageId={} attempts={}",
                            event.getString("messageId"),
                            attempt);
                }
                return reject(message, retry);
            }
            inventory.updateInventory(productId, event.getJsonObject("quantity").getLong("value"));
            return message.ack();
        } catch (RuntimeException failure) {
            log.warn("Rejected invalid inventory event", failure);
            return message.nack(failure, Metadata.of(new RabbitMQRejectMetadata(false)));
        }
    }

    private CompletionStage<Void> reject(Message<?> message, boolean requeue) {
        return message.nack(
                new IllegalStateException("Controlled inventory failure"),
                Metadata.of(new RabbitMQRejectMetadata(requeue)));
    }
}
