package pl.sages.order.domain.order;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import pl.sages.order.domain.inventory.InventoryService;

@ApplicationScoped
@org.jmolecules.ddd.annotation.Service
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class OrderService {
    private final OrderChangeRecorder changes;
    private final OrderPlacedRecorder placedRecorder;
    private final OrderCreatedPublisher createdPublisher;
    private final OrderItemPublisher publisher;
    private final OrderRepository orderRepository;
    private final Instance<DiscountPolicy> discountPolicies;
    private final InventoryService inventoryService;

    @Transactional
    public Optional<FullOrder> fetchFullOrder(OrderId orderId) {
        return orderRepository
                .findOne(orderId)
                .map(order -> new FullOrder(order, List.copyOf(order.getItems())));
    }

    @Transactional
    public List<FullOrder> fetchOrderByCustomerId(Long customerId) {
        if (customerId == null || customerId <= 0) {
            throw new IllegalArgumentException("Customer id must be positive");
        }
        return orderRepository.findByCustomerId(customerId).stream()
                .map(order -> new FullOrder(order, List.copyOf(order.getItems())))
                .toList();
    }

    @Transactional
    public Optional<Order> fetchBasicOrderInfo(OrderId orderId) {
        return orderRepository.findOne(orderId);
    }

    @Transactional
    public OrderId createOrder(Long customerId) {
        Order order = new Order(customerId);
        orderRepository.upsert(order);
        createdPublisher.publish(
                new OrderCreatedEvent(
                        java.util.UUID.randomUUID(),
                        1,
                        order.getId().id(),
                        customerId,
                        java.time.Instant.now()));
        changes.changed(order.getId());
        return order.getId();
    }

    @Transactional
    public boolean addItem(OrderId orderId, Long productId, Quantity quantity, Price price) {
        return orderRepository
                .findOne(orderId)
                .map(
                        order -> {
                            order.addItem(productId, quantity, price);
                            applyDiscounts(order);
                            publisher.publish(
                                    new OrderItemAdded(
                                            java.util.UUID.randomUUID(),
                                            orderId,
                                            productId,
                                            quantity,
                                            java.time.Instant.now()));
                            changes.changed(orderId);
                            return true;
                        })
                .orElse(false);
    }

    @Transactional
    public Optional<Boolean> removeItem(OrderId orderId, Long productId) {
        return orderRepository
                .findOne(orderId)
                .map(
                        order -> {
                            boolean removed = order.removeItem(productId);
                            if (removed) {
                                applyDiscounts(order);
                                changes.changed(orderId);
                            }
                            return removed;
                        });
    }

    private void applyDiscounts(Order order) {
        Discount discount =
                discountPolicies.stream()
                        .filter(policy -> policy.isApplicable(order))
                        .map(policy -> policy.calculateDiscount(order))
                        .max(Discount::compareTo)
                        .orElse(Discount.NONE);
        order.applyDiscount(discount);
    }

    @Transactional
    public boolean applyDiscount(OrderId orderId, Discount discount) {
        return orderRepository
                .findOne(orderId)
                .map(
                        order -> {
                            order.applyDiscount(discount);
                            changes.changed(orderId);
                            return true;
                        })
                .orElse(false);
    }

    @Transactional
    public boolean placeOrder(OrderId orderId) {
        return orderRepository
                .findOne(orderId)
                .map(
                        order -> {
                            if (order.markPlaced()) {
                                placedRecorder.record(
                                        new OrderPlacedEvent(
                                                java.util.UUID.randomUUID(),
                                                1,
                                                orderId.id(),
                                                order.getCustomerId(),
                                                Long.toString(order.getTotalPrice()),
                                                order.currency(),
                                                java.time.Instant.now()));
                                changes.changed(orderId);
                            }
                            return true;
                        })
                .orElse(false);
    }

    @Transactional
    public void processOrder(OrderId orderId) {
        Order order = orderRepository.findOne(orderId).orElseThrow();
        order.getItems()
                .forEach(
                        item ->
                                inventoryService.updateInventory(
                                        item.getProductId(), item.getQuantity().value()));
    }

    @Transactional
    public List<OrderProducts> openOrderProducts() {
        try (var stream = orderRepository.findMany()) {
            return stream.filter(order -> !order.isPlaced())
                    .map(
                            order ->
                                    new OrderProducts(
                                            order.getId(),
                                            order.getItems().stream()
                                                    .map(OrderItem::getProductId)
                                                    .distinct()
                                                    .toList()))
                    .toList();
        }
    }

    @Transactional
    public boolean replacePrices(OrderId id, Map<Long, Price> prices) {
        return orderRepository
                .findOne(id)
                .map(
                        order -> {
                            boolean changed = order.replacePrices(prices);
                            if (changed) {
                                applyDiscounts(order);
                                changes.changed(id);
                            }
                            return changed;
                        })
                .orElse(false);
    }

    public record OrderProducts(OrderId orderId, List<Long> productIds) {}

    public record FullOrder(Order order, List<OrderItem> items) {}
}
