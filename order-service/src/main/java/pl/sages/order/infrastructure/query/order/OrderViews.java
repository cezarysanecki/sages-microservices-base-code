package pl.sages.order.infrastructure.query.order;

import java.time.LocalDate;
import java.util.List;
import pl.sages.order.domain.order.Order;

public final class OrderViews {
    private OrderViews() {}

    public static FullOrderView from(Order order) {
        return new FullOrderView(
                new OrderView(
                        order.getId().id(),
                        order.getOrderDate(),
                        order.getCustomerId(),
                        order.getDiscount().jsonValue(),
                        Long.toString(order.getSubtotalPrice()),
                        Long.toString(order.getTotalPrice()),
                        order.isPlaced(),
                        order.getVersion()),
                order.getOrderItems().stream()
                        .map(
                                item ->
                                        new OrderItemView(
                                                item.getId(),
                                                item.getProductId(),
                                                new QuantityView(item.getQuantity().value()),
                                                new PriceView(
                                                        Long.toString(item.getPrice().value()),
                                                        item.getPrice().currency()),
                                                Long.toString(item.getTotalPrice())))
                        .toList());
    }

    public record FullOrderView(OrderView order, List<OrderItemView> items) {}

    public record OrderView(
            Long id,
            LocalDate orderDate,
            Long customerId,
            String discount,
            String subtotalPrice,
            String totalPrice,
            boolean placed,
            long version) {}

    public record OrderItemView(
            Long id, Long productId, QuantityView quantity, PriceView price, String totalPrice) {}

    public record QuantityView(int value) {}

    public record PriceView(String value, String currency) {}
}
