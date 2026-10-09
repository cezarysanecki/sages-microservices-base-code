package pl.sages.order.infrastructure.persistence;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox_message")
public class OutboxMessage {
    @Id
    @Column(name = "message_id")
    public UUID messageId;

    @Column(name = "aggregate_id", nullable = false)
    public long aggregateId;

    @Column(name = "topic", nullable = false)
    public String topic;

    @Column(name = "payload", nullable = false, columnDefinition = "text")
    public String payload;

    @Column(name = "status", nullable = false)
    public String status;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt;

    @Column(name = "attempts", nullable = false)
    public int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    public Instant nextAttemptAt;

    protected OutboxMessage() {}

    public OutboxMessage(UUID messageId, long aggregateId, String topic, String payload) {
        this.messageId = messageId;
        this.aggregateId = aggregateId;
        this.topic = topic;
        this.payload = payload;
        this.status = "PENDING";
        this.createdAt = Instant.now();
        this.nextAttemptAt = createdAt;
    }
}
