package pl.sages.order.domain.order.command;

import pl.sages.order.domain.order.OrderId;

public record PlaceOrderCommand(OrderId orderId) {}
