package pl.sages.product.infrastructure.saga;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "processed_command")
class ProcessedSagaCommand extends PanacheEntityBase {
    protected ProcessedSagaCommand() {}

    @Id
    @Column(name = "command_id")
    UUID commandId;

    @Column(name = "payload_hash", nullable = false, length = 64)
    String payloadHash;

    @Column(name = "result_json", nullable = false, columnDefinition = "text")
    String resultJson;

    @Column(name = "processed_at", nullable = false)
    Instant processedAt;
}

@Entity
@Table(name = "saga_reply_outbox")
class SagaReplyOutbox extends PanacheEntityBase {
    protected SagaReplyOutbox() {}

    @Id
    @Column(name = "message_id")
    UUID messageId;

    @Column(name = "command_id", nullable = false, unique = true)
    UUID commandId;

    @Column(name = "payload", nullable = false, columnDefinition = "text")
    String payload;

    @Column(name = "delivered_at")
    Instant deliveredAt;
}
