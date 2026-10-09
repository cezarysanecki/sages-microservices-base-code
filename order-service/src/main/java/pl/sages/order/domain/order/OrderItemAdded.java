package pl.sages.order.domain.order;

import java.time.Instant;
import java.util.UUID;

public record OrderItemAdded(
        UUID messageId, OrderId orderId, Long productId, Quantity quantity, Instant occurredAt) {}
