package pl.sages.order.domain.eventorder;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jmolecules.ddd.annotation.AggregateRoot;
import pl.sages.order.domain.order.Discount;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;

@AggregateRoot
public final class EventOrder {
    private EventOrder() {}

    public record Line(long productId, Quantity quantity, Price price) {
        public Line {
            if (productId <= 0) {
                throw new IllegalArgumentException("Positive product required");
            }
            Objects.requireNonNull(quantity);
            Objects.requireNonNull(price);
        }
    }

    public record State(
            long orderId,
            long version,
            long customerId,
            LocalDate date,
            List<Line> items,
            Discount discount,
            boolean placed) {
        public State {
            if (orderId <= 0 || version <= 0 || customerId <= 0) {
                throw new IllegalArgumentException("Invalid order state");
            }
            Objects.requireNonNull(date);
            Objects.requireNonNull(discount);
            items = List.copyOf(items);
            var unique = new HashSet<Long>();
            String currency = null;
            long subtotal = 0;
            for (var line : items) {
                if (!unique.add(line.productId())) {
                    throw new IllegalArgumentException("Duplicate product");
                }
                if (currency != null && !currency.equals(line.price().currency())) {
                    throw new IllegalArgumentException("Mixed currencies");
                }
                currency = line.price().currency();
                subtotal = Math.addExact(subtotal, line.price().multiply(line.quantity()).value());
            }
            if (placed && items.isEmpty()) {
                throw new IllegalArgumentException("Empty placed order");
            }
        }

        public Price total() {
            if (items.isEmpty()) {
                return new Price(0, "PLN");
            }
            long subtotal = 0;
            for (var line : items) {
                subtotal = Math.addExact(subtotal, line.price().multiply(line.quantity()).value());
            }
            return new Price(discount.applyTo(subtotal), items.getFirst().price().currency());
        }
    }

    public record Recorded(
            UUID eventId,
            long orderId,
            long version,
            Instant occurredAt,
            int schemaVersion,
            OrderEvent event) {
        public Recorded {
            Objects.requireNonNull(eventId);
            Objects.requireNonNull(occurredAt);
            Objects.requireNonNull(event);
            if (schemaVersion != 1) {
                throw new IllegalArgumentException("Unsupported event schema");
            }
        }
    }

    public static State apply(State before, Recorded recorded) {
        if (recorded.version() != (before == null ? 1 : before.version() + 1)
                || before != null && recorded.orderId() != before.orderId()) {
            throw new IllegalArgumentException("Non-contiguous stream");
        }
        if (recorded.event() instanceof OrderEvent.Created created) {
            if (before != null) {
                throw new IllegalArgumentException("Order already created");
            }
            return new State(
                    recorded.orderId(),
                    1,
                    created.customerId(),
                    created.date(),
                    List.of(),
                    Discount.NONE,
                    false);
        }
        if (before == null || before.placed()) {
            throw new IllegalArgumentException("Order is not editable");
        }
        var items = new ArrayList<>(before.items());
        Discount discount = before.discount();
        boolean placed = false;
        switch (recorded.event()) {
            case OrderEvent.ItemAdded added -> {
                items.removeIf(line -> line.productId() == added.productId());
                // Currency consistency includes the item being replaced, just like task 01.
                if (!before.items().isEmpty()
                        && !before.items()
                                .getFirst()
                                .price()
                                .currency()
                                .equals(added.price().currency())) {
                    throw new IllegalArgumentException("Mixed currencies");
                }
                items.add(new Line(added.productId(), added.quantity(), added.price()));
            }
            case OrderEvent.DiscountApplied applied -> {
                discount = items.isEmpty() ? Discount.NONE : applied.discount();
            }
            case OrderEvent.Placed ignored -> {
                if (items.isEmpty()) {
                    throw new IllegalArgumentException("Cannot place empty order");
                }
                placed = true;
            }
            case OrderEvent.Created ignored ->
                    throw new IllegalArgumentException("Duplicate creation");
        }
        return new State(
                before.orderId(),
                recorded.version(),
                before.customerId(),
                before.date(),
                items,
                discount,
                placed);
    }

    public static State replay(State snapshot, List<Recorded> events) {
        State state = snapshot;
        for (var event : events) {
            state = apply(state, event);
        }
        return Objects.requireNonNull(state, "Missing creation event");
    }
}
