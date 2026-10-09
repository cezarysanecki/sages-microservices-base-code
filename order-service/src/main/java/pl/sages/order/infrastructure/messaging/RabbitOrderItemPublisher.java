package pl.sages.order.infrastructure.messaging;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.concurrent.TimeUnit;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import pl.sages.order.domain.order.OrderItemAdded;
import pl.sages.order.domain.order.OrderItemPublisher;

@ApplicationScoped
public class RabbitOrderItemPublisher implements OrderItemPublisher {
    private final Emitter<OrderItemAdded> emitter;

    @Inject
    public RabbitOrderItemPublisher(
            @Channel("order-item-added-out") Emitter<OrderItemAdded> emitter) {
        this.emitter = emitter;
    }

    public void publish(OrderItemAdded event) {
        try {
            emitter.send(event).toCompletableFuture().orTimeout(5, TimeUnit.SECONDS).join();
        } catch (RuntimeException failure) {
            throw new PublicationFailure(failure);
        }
    }
}
