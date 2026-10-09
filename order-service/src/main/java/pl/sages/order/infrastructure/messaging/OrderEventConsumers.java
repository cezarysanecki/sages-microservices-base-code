package pl.sages.order.infrastructure.messaging;

import io.vertx.core.json.JsonObject;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;

@ApplicationScoped
@Slf4j
public class OrderEventConsumers {
    private final Set<String> inventory = ConcurrentHashMap.newKeySet();
    private final Set<String> billing = ConcurrentHashMap.newKeySet();

    public boolean inventoryReceived(String id) {
        return inventory.contains(id);
    }

    public boolean billingReceived(String id) {
        return billing.contains(id);
    }

    @Incoming("orders-in")
    CompletionStage<Void> inventory(Message<String> message) {
        return receive(message, inventory, "Inventory");
    }

    @Incoming("billing-orders-in")
    CompletionStage<Void> billing(Message<String> message) {
        return receive(message, billing, "Billing");
    }

    private CompletionStage<Void> receive(
            Message<String> message, Set<String> received, String context) {
        try {
            JsonObject event = new JsonObject(message.getPayload());
            if (event.getInteger("schemaVersion", 0) != 1
                    || event.getString("eventId") == null
                    || event.getLong("orderId", 0L) <= 0) {
                throw new IllegalArgumentException("Invalid order event");
            }
            received.add(event.getString("eventId"));
            log.info(
                    "{} received eventId={} orderId={}",
                    context,
                    event.getString("eventId"),
                    event.getLong("orderId"));
            return message.ack();
        } catch (RuntimeException failure) {
            return message.nack(failure);
        }
    }
}
