package pl.sages.order.domain.saga;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(
        name = "order_saga",
        uniqueConstraints =
                @UniqueConstraint(name = "uk_order_saga_order", columnNames = "order_id"))
public class OrderSaga {
    @Id
    @Column(name = "id")
    private UUID id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private long orderId;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private long customerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false)
    private SagaState state;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "failure_code")
    private String failureCode;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected OrderSaga() {}

    public static OrderSaga start(long orderId, long customerId) {
        var saga = new OrderSaga();
        saga.id = UUID.randomUUID();
        saga.orderId = orderId;
        saga.customerId = customerId;
        saga.state = SagaState.STARTED;
        saga.updatedAt = Instant.now();
        return saga;
    }

    private static final Map<SagaState, Set<SagaState>> NEXT =
            Map.of(
                    SagaState.STARTED, Set.of(SagaState.RESERVING_INVENTORY),
                    SagaState.RESERVING_INVENTORY,
                            Set.of(SagaState.INVENTORY_RESERVED, SagaState.COMPENSATED),
                    SagaState.INVENTORY_RESERVED, Set.of(SagaState.CHARGING_PAYMENT),
                    SagaState.CHARGING_PAYMENT,
                            Set.of(SagaState.PAYMENT_CHARGED, SagaState.RELEASING_INVENTORY),
                    SagaState.PAYMENT_CHARGED,
                            Set.of(SagaState.COMPLETED, SagaState.REFUNDING_PAYMENT),
                    SagaState.REFUNDING_PAYMENT, Set.of(SagaState.RELEASING_INVENTORY),
                    SagaState.RELEASING_INVENTORY, Set.of(SagaState.COMPENSATED));

    public void moveTo(SagaState next) {
        if (state.terminal()
                || (next != SagaState.MANUAL_INTERVENTION
                        && !NEXT.getOrDefault(state, Set.of()).contains(next))) {
            throw new IllegalStateException("Illegal saga transition");
        }
        state = next;
        updatedAt = Instant.now();
    }

    public void fail(String code) {
        failureCode = code;
        updatedAt = Instant.now();
    }

    public UUID id() {
        return id;
    }

    public long orderId() {
        return orderId;
    }

    public long customerId() {
        return customerId;
    }

    public SagaState state() {
        return state;
    }

    public String failureCode() {
        return failureCode;
    }

    public Instant updatedAt() {
        return updatedAt;
    }
}
