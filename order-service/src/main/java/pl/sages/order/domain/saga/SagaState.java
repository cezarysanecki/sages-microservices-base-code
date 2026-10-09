package pl.sages.order.domain.saga;

public enum SagaState {
    STARTED,
    RESERVING_INVENTORY,
    INVENTORY_RESERVED,
    CHARGING_PAYMENT,
    PAYMENT_CHARGED,
    RELEASING_INVENTORY,
    REFUNDING_PAYMENT,
    COMPLETED,
    COMPENSATED,
    MANUAL_INTERVENTION;

    public boolean terminal() {
        return this == COMPLETED || this == COMPENSATED || this == MANUAL_INTERVENTION;
    }
}
