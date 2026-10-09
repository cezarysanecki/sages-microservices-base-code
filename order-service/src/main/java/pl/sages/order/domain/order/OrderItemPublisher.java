package pl.sages.order.domain.order;

public interface OrderItemPublisher {
    void publish(OrderItemAdded event);

    class PublicationFailure extends RuntimeException {
        public PublicationFailure(Throwable cause) {
            super("RabbitMQ publication was not confirmed", cause);
        }
    }
}
