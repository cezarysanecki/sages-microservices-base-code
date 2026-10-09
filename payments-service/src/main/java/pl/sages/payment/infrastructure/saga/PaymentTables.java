package pl.sages.payment.infrastructure.saga;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "saga_payment_account")
class SagaPaymentAccount extends PanacheEntityBase {
    protected SagaPaymentAccount() {}

    @Id
    @Column(name = "account_id")
    String accountId;

    @Column(name = "balance", nullable = false)
    long balance;
}

@Entity
@Table(name = "saga_payment_ledger")
class SagaPaymentLedger extends PanacheEntityBase {
    protected SagaPaymentLedger() {}

    @Id
    @Column(name = "saga_id")
    UUID sagaId;

    @Column(name = "account_id", nullable = false)
    String accountId;

    @Column(name = "amount", nullable = false)
    long amount;

    @Column(name = "charge_count", nullable = false)
    int chargeCount;

    @Column(name = "refund_count", nullable = false)
    int refundCount;
}
