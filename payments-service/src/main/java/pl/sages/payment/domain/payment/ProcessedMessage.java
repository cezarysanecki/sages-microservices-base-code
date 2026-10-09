package pl.sages.payment.domain.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "processed_message")
public class ProcessedMessage {
    @Id
    @Column(name = "message_id")
    public UUID messageId;

    @Column(name = "payload_hash", nullable = false, length = 64)
    public String payloadHash;

    @Column(name = "processed_at", nullable = false)
    public Instant processedAt;

    protected ProcessedMessage() {}
}
