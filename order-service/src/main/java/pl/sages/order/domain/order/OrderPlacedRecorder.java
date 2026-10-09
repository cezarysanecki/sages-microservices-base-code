package pl.sages.order.domain.order;

public interface OrderPlacedRecorder {
    void record(OrderPlacedEvent event);
}
