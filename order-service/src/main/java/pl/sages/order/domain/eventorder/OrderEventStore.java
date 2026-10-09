package pl.sages.order.domain.eventorder;

public interface OrderEventStore {
    record Loaded(EventOrder.State state, int replayedEvents, boolean snapshotUsed) {}

    class Conflict extends RuntimeException {
        public Conflict() {
            super("Expected version does not match");
        }
    }

    class Missing extends RuntimeException {
        public Missing() {
            super("Event order not found");
        }
    }

    EventOrder.Recorded create(long customerId);

    Loaded load(long orderId, boolean fullReplay);

    EventOrder.Recorded append(long orderId, long expectedVersion, OrderEvent event);

    void snapshot(EventOrder.State state);
}
