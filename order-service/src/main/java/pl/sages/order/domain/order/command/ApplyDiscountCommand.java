package pl.sages.order.domain.order.command;

import pl.sages.order.domain.order.Discount;
import pl.sages.order.domain.order.OrderId;

public record ApplyDiscountCommand(OrderId orderId, Discount discount) {}
