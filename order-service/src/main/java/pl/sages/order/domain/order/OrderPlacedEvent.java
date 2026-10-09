package pl.sages.order.domain.order;

import java.time.Instant;
import java.util.UUID;

public record OrderPlacedEvent(
        UUID messageId,
        int schemaVersion,
        Long orderId,
        Long customerId,
        String totalPrice,
        String currency,
        Instant occurredAt) {}
