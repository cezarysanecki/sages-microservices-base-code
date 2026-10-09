package pl.sages.order.domain.order.command;

import pl.sages.order.domain.order.OrderId;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;

public record AddOrderItemCommand(
        OrderId orderId, Long productId, Quantity quantity, Price price) {}
