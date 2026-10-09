package pl.sages.order.infrastructure.saga;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "saga_command_outbox")
class SagaCommandOutbox extends PanacheEntityBase {
    protected SagaCommandOutbox() {}

    @Id
    @Column(name = "command_id")
    UUID commandId;

    @Column(name = "saga_id", nullable = false)
    UUID sagaId;

    @Column(name = "action", nullable = false)
    String action;

    @Column(name = "payload", nullable = false, columnDefinition = "text")
    String payload;

    @Column(name = "status", nullable = false)
    String status;

    @Column(name = "attempts", nullable = false)
    int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    Instant nextAttemptAt;

    @Column(name = "lease_until")
    Instant leaseUntil;
}

@Entity
@Table(name = "saga_inbox")
class SagaInbox extends PanacheEntityBase {
    protected SagaInbox() {}

    @Id
    @Column(name = "message_id")
    UUID messageId;

    @Column(name = "received_at", nullable = false)
    Instant receivedAt;
}

@Entity
@Table(name = "saga_history")
class SagaHistory extends PanacheEntityBase {
    protected SagaHistory() {}

    @Id
    @Column(name = "id")
    UUID id;

    @Column(name = "saga_id", nullable = false)
    UUID sagaId;

    @Column(name = "sequence_number", nullable = false)
    int sequenceNumber;

    @Column(name = "state", nullable = false)
    String state;

    @Column(name = "changed_at", nullable = false)
    Instant changedAt;
}
