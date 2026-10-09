package pl.sages.order.domain.order;

public interface OrderChangeRecorder {
    void changed(OrderId id);
}
