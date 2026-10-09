package pl.sages.order.domain.order;

public interface OrderCreatedPublisher {
    void publish(OrderCreatedEvent event);
}
