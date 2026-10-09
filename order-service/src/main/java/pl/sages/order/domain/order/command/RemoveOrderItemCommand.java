package pl.sages.order.domain.order.command;

import pl.sages.order.domain.order.OrderId;

public record RemoveOrderItemCommand(OrderId orderId, Long productId) {}
