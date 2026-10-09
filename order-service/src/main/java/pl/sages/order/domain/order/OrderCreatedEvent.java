package pl.sages.order.domain.order;

import java.time.Instant;
import java.util.UUID;

public record OrderCreatedEvent(
        UUID eventId, int schemaVersion, Long orderId, Long customerId, Instant occurredAt) {}
