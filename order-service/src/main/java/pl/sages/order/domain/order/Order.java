package pl.sages.order.domain.order;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter(AccessLevel.PACKAGE)
@Entity
@Table(name = "orders")
@org.jmolecules.ddd.annotation.AggregateRoot
public class Order implements org.jmolecules.ddd.types.AggregateRoot<Order, OrderId> {
    @org.jmolecules.ddd.annotation.Identity
    @EmbeddedId
    @Setter(AccessLevel.NONE)
    private OrderId id;

    @Version
    @Column(name = "version", nullable = false)
    @Setter(AccessLevel.NONE)
    private long version;

    @Column(name = "order_date", nullable = false)
    private LocalDate orderDate;

    @org.jmolecules.ddd.annotation.Association
    @Column(name = "customer_id", nullable = false)
    private Long customerId; // związek z agregatem Customer

    @JsonIgnore
    @Getter(AccessLevel.PACKAGE)
    @OneToMany(orphanRemoval = true, cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id", nullable = false)
    private List<OrderItem> items = new ArrayList<>(); // związek z encją OrderItem

    @Embedded
    @Setter(AccessLevel.NONE)
    private Discount discount = Discount.NONE;

    @Column(name = "placed", nullable = false)
    @Setter(AccessLevel.NONE)
    private boolean placed;

    @Column(name = "process_state", nullable = false)
    @Setter(AccessLevel.NONE)
    private String processState = "NONE";

    public void beginSaga() {
        if (placed) {
            throw new IllegalArgumentException("Order already submitted");
        }
        markPlaced();
        processState = "RUNNING";
    }

    public void completeSaga() {
        if (!processState.equals("RUNNING")) {
            throw new IllegalStateException("No active saga");
        }
        processState = "COMPLETED";
    }

    public void rejectSaga() {
        if (!processState.equals("RUNNING")) {
            throw new IllegalStateException("No active saga");
        }
        processState = "REJECTED";
    }

    private void requireEditable() {
        if (placed) {
            throw new IllegalArgumentException("Submitted order is immutable");
        }
    }

    public boolean markPlaced() {
        if (placed) {
            return false;
        }
        if (items.isEmpty()) {
            throw new IllegalArgumentException("Cannot place an empty order");
        }
        placed = true;
        return true;
    }

    public Order(Long customerId) {
        this(customerId, LocalDate.now());
    }

    public Order(Long customerId, LocalDate orderDate) {
        if (customerId == null || customerId <= 0) {
            throw new IllegalArgumentException("Positive customer id required");
        }
        this.customerId = customerId;
        this.orderDate = Objects.requireNonNull(orderDate, "orderDate");
    }

    public void assignIdentity(OrderId identity) {
        if (id != null) {
            throw new IllegalStateException("Identity already assigned");
        }
        id = Objects.requireNonNull(identity);
    }

    public void applyDiscount(Discount discount) {
        requireEditable();
        Objects.requireNonNull(discount, "discount");
        this.discount = items.isEmpty() ? Discount.NONE : discount;
    }

    @JsonFormat(shape = JsonFormat.Shape.STRING)
    public long getSubtotalPrice() {
        return items.stream().mapToLong(OrderItem::getTotalPrice).reduce(0L, Math::addExact);
    }

    public String currency() {
        return items.isEmpty() ? null : items.getFirst().getPrice().currency();
    }

    // required for hibernate
    protected Order() {}

    // METODY BIZNESOWE zmieniające stan agregatu:

    public boolean addItem(Long productId, Quantity quantity, Price price) {
        requireEditable();
        if (productId == null || productId <= 0) {
            throw new IllegalArgumentException("Positive product id required");
        }
        Objects.requireNonNull(quantity, "quantity");
        Objects.requireNonNull(price, "price");
        if (!items.isEmpty() && !currency().equals(price.currency())) {
            throw new IllegalArgumentException("Cannot mix currencies within an order");
        }
        long candidate = price.multiply(quantity).value();
        for (OrderItem item : items) {
            if (!item.getProductId().equals(productId)) {
                candidate = Math.addExact(candidate, item.getTotalPrice());
            }
        }
        OrderItem replacement = new OrderItem(productId, quantity, price);
        for (int index = 0; index < items.size(); index++) {
            if (items.get(index).getProductId().equals(productId)) {
                items.set(index, replacement);
                return true;
            }
        }
        items.add(replacement);
        return true;
    }

    public boolean replacePrices(Map<Long, Price> prices) {
        if (placed) {
            return false;
        }
        long total = 0;
        boolean changed = false;
        for (var item : items) {
            Price candidate = prices.getOrDefault(item.getProductId(), item.getPrice());
            if (!candidate.currency().equals(currency())) {
                candidate = item.getPrice();
            }
            total = Math.addExact(total, candidate.multiply(item.getQuantity()).value());
            changed |= !candidate.equals(item.getPrice());
        }
        if (changed) {
            for (var item : items) {
                Price candidate = prices.get(item.getProductId());
                if (candidate != null && candidate.currency().equals(currency())) {
                    item.setPrice(candidate);
                }
            }
        }
        return changed;
    }

    public boolean removeItem(Long productId) {
        requireEditable();
        if (productId == null || productId <= 0) {
            throw new IllegalArgumentException("Positive product id required");
        }
        boolean removed = items.removeIf(item -> item.getProductId().equals(productId));
        if (items.isEmpty()) {
            discount = Discount.NONE;
        }
        return removed;
    }

    @JsonFormat(shape = JsonFormat.Shape.STRING)
    public long getTotalPrice() {
        return discount.applyTo(getSubtotalPrice());
    }

    public List<OrderItem> getOrderItems() {
        return List.copyOf(items);
    }

    public void increaseDiscountBy(BigDecimal points) {
        requireEditable();
        if (points == null || points.signum() <= 0) {
            throw new IllegalArgumentException("Positive percentage points required");
        }
        if (items.isEmpty()) {
            throw new IllegalArgumentException("Cannot discount an empty order");
        }
        discount = Discount.of(discount.percentage().add(points));
    }
}
