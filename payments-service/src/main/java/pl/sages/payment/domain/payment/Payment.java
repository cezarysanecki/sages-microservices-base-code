package pl.sages.payment.domain.payment;

import jakarta.persistence.*;
import java.util.UUID;
import lombok.Getter;

@Entity
@Table(
        name = "payment",
        uniqueConstraints =
                @UniqueConstraint(name = "payment_order_unique", columnNames = "order_id"))
@Getter
public class Payment {
    @Id
    @SequenceGenerator(
            name = "payment_ids",
            sequenceName = "payment_identifiers",
            allocationSize = 1)
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "payment_ids")
    @Column(name = "id")
    private Long id;

    @Column(name = "order_id", nullable = false)
    private long orderId;

    @Column(name = "amount", nullable = false)
    private long amount;

    @Column(name = "currency", nullable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private PaymentStatus status;

    @Column(name = "message_id", nullable = false, unique = true)
    private UUID messageId;

    public void markProcessing() {
        if (status == PaymentStatus.WAITING) {
            status = PaymentStatus.PROCESSING;
        }
    }

    public void authorize() {
        if (status == PaymentStatus.CANCELLED) {
            throw new IllegalStateException("Cancelled payment");
        }
        status = PaymentStatus.SUCCESS;
    }

    protected Payment() {}

    public Payment(UUID messageId, long orderId, long amount, String currency) {
        if (messageId == null
                || orderId <= 0
                || amount < 0
                || !("PLN".equals(currency) || "USD".equals(currency))) {
            throw new IllegalArgumentException("Invalid payment");
        }
        this.messageId = messageId;
        this.orderId = orderId;
        this.amount = amount;
        this.currency = currency;
        this.status = PaymentStatus.WAITING;
    }
}
