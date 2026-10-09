package pl.sages.order.infrastructure.eventorder;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.AttributeOverrides;
import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import pl.sages.order.domain.eventorder.EventOrder;
import pl.sages.order.domain.eventorder.OrderEvent;
import pl.sages.order.domain.order.Discount;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;

@Entity
@Table(name = "event_order_stream")
class EventOrderStream {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "order_id")
    Long id;

    @Column(name = "stream_version", nullable = false)
    long version;

    protected EventOrderStream() {}
}

@Entity
@Table(
        name = "stored_order_event",
        uniqueConstraints = @UniqueConstraint(columnNames = {"order_id", "stream_version"}))
@Inheritance(strategy = InheritanceType.JOINED)
@DiscriminatorColumn(name = "event_type")
@Immutable
abstract class StoredOrderEvent {
    @Id
    @Column(name = "event_id", updatable = false)
    UUID id;

    @Column(name = "order_id", nullable = false, updatable = false)
    long orderId;

    @Column(name = "stream_version", nullable = false, updatable = false)
    long version;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    Instant occurredAt;

    @Column(name = "schema_version", nullable = false, updatable = false)
    int schemaVersion;

    protected StoredOrderEvent() {}

    abstract OrderEvent toDomain();

    static StoredOrderEvent from(EventOrder.Recorded recorded) {
        StoredOrderEvent row =
                switch (recorded.event()) {
                    case OrderEvent.Created created -> new StoredOrderCreated(created);
                    case OrderEvent.ItemAdded added -> new StoredOrderItemAdded(added);
                    case OrderEvent.DiscountApplied applied ->
                            new StoredOrderDiscountApplied(applied);
                    case OrderEvent.Placed ignored -> new StoredOrderPlaced();
                };
        row.id = recorded.eventId();
        row.orderId = recorded.orderId();
        row.version = recorded.version();
        row.occurredAt = recorded.occurredAt();
        row.schemaVersion = recorded.schemaVersion();
        return row;
    }
}

@Entity
@Table(name = "order_created_event")
@PrimaryKeyJoinColumn(name = "event_id")
@DiscriminatorValue("created")
class StoredOrderCreated extends StoredOrderEvent {
    @Column(name = "customer_id", nullable = false, updatable = false)
    private long customerId;

    @Column(name = "order_date", nullable = false, updatable = false)
    private LocalDate date;

    protected StoredOrderCreated() {}

    StoredOrderCreated(OrderEvent.Created event) {
        customerId = event.customerId();
        date = event.date();
    }

    @Override
    OrderEvent toDomain() {
        return new OrderEvent.Created(customerId, date);
    }
}

@Entity
@Table(name = "order_item_added_event")
@PrimaryKeyJoinColumn(name = "event_id")
@DiscriminatorValue("item_added")
class StoredOrderItemAdded extends StoredOrderEvent {
    @Column(name = "product_id", nullable = false, updatable = false)
    private long productId;

    @Embedded
    @AttributeOverride(
            name = "value",
            column = @Column(name = "quantity", nullable = false, updatable = false))
    private Quantity quantity;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(
                name = "value",
                column = @Column(name = "price", nullable = false, updatable = false)),
        @AttributeOverride(
                name = "currency",
                column =
                        @Column(name = "currency", nullable = false, length = 3, updatable = false))
    })
    private Price price;

    protected StoredOrderItemAdded() {}

    StoredOrderItemAdded(OrderEvent.ItemAdded event) {
        productId = event.productId();
        quantity = event.quantity();
        price = event.price();
    }

    @Override
    OrderEvent toDomain() {
        return new OrderEvent.ItemAdded(productId, quantity, price);
    }
}

@Entity
@Table(name = "order_discount_applied_event")
@PrimaryKeyJoinColumn(name = "event_id")
@DiscriminatorValue("discount_applied")
class StoredOrderDiscountApplied extends StoredOrderEvent {
    @Embedded
    @AttributeOverride(
            name = "percentage",
            column =
                    @Column(
                            name = "discount",
                            nullable = false,
                            precision = 5,
                            scale = 2,
                            updatable = false))
    private Discount discount;

    protected StoredOrderDiscountApplied() {}

    StoredOrderDiscountApplied(OrderEvent.DiscountApplied event) {
        discount = event.discount();
    }

    @Override
    OrderEvent toDomain() {
        return new OrderEvent.DiscountApplied(discount);
    }
}

@Entity
@Table(name = "order_placed_event")
@PrimaryKeyJoinColumn(name = "event_id")
@DiscriminatorValue("placed")
class StoredOrderPlaced extends StoredOrderEvent {
    protected StoredOrderPlaced() {}

    @Override
    OrderEvent toDomain() {
        return new OrderEvent.Placed();
    }
}

@Entity
@Table(name = "event_order_snapshot")
class StoredOrderSnapshot {
    @Id
    @Column(name = "order_id")
    long orderId;

    @Column(name = "stream_version", nullable = false)
    long version;

    @Column(name = "schema_version", nullable = false)
    int schemaVersion;

    @Column(name = "checksum", nullable = false, length = 64)
    String checksum;

    @Column(name = "payload", nullable = false, columnDefinition = "TEXT")
    String payload;

    protected StoredOrderSnapshot() {}
}
