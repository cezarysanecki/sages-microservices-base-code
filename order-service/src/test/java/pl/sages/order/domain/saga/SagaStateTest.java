package pl.sages.order.domain.saga;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class SagaStateTest {
    @Test
    void compensationNeedsConfirmedChargeAndRefundThenRelease() {
        var saga = OrderSaga.start(1, 42);
        saga.moveTo(SagaState.RESERVING_INVENTORY);
        assertThrows(IllegalStateException.class, () -> saga.moveTo(SagaState.REFUNDING_PAYMENT));
        saga.moveTo(SagaState.INVENTORY_RESERVED);
        saga.moveTo(SagaState.CHARGING_PAYMENT);
        assertThrows(IllegalStateException.class, () -> saga.moveTo(SagaState.COMPLETED));
        saga.moveTo(SagaState.PAYMENT_CHARGED);
        saga.moveTo(SagaState.REFUNDING_PAYMENT);
        assertThrows(IllegalStateException.class, () -> saga.moveTo(SagaState.COMPENSATED));
        saga.moveTo(SagaState.RELEASING_INVENTORY);
        saga.moveTo(SagaState.COMPENSATED);
        assertThrows(IllegalStateException.class, () -> saga.moveTo(SagaState.CHARGING_PAYMENT));
    }

    @Test
    void unknownOutcomeIsTerminalForAutomaticRecovery() {
        var saga = OrderSaga.start(2, 42);
        saga.moveTo(SagaState.RESERVING_INVENTORY);
        saga.fail("RESERVE_TIMEOUT");
        saga.moveTo(SagaState.MANUAL_INTERVENTION);
        assertTrue(saga.state().terminal());
        assertEquals("RESERVE_TIMEOUT", saga.failureCode());
        assertThrows(IllegalStateException.class, () -> saga.moveTo(SagaState.COMPENSATED));
    }
}
