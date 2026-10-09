package pl.sages.payment.domain.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "bank_authorization_command")
public class BankAuthorizationCommand {
    @Id
    @Column(name = "command_id")
    public UUID commandId;

    @Column(name = "order_id", nullable = false, unique = true)
    public long orderId;

    @Column(name = "amount", nullable = false)
    public long amount;

    @Column(name = "currency", nullable = false)
    public String currency;

    @Column(name = "status", nullable = false)
    public String status;

    @Column(name = "authorization_id")
    public UUID authorizationId;

    @Column(name = "attempts", nullable = false)
    public int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    public Instant nextAttemptAt;

    protected BankAuthorizationCommand() {}

    public BankAuthorizationCommand(long orderId, long amount, String currency) {
        commandId = UUID.randomUUID();
        this.orderId = orderId;
        this.amount = amount;
        this.currency = currency;
        status = "PENDING";
        nextAttemptAt = Instant.now();
    }
}
