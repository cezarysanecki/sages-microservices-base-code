package pl.sages.order.infrastructure.health;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.microprofile.health.HealthCheckResponse;
import org.junit.jupiter.api.Test;

class OrderProcessHealthCheckTest {
    @Test
    void unrecoverableLocalFailureChangesOnlyTheLocalProcessSignal() {
        var check = new OrderProcessHealthCheck();
        assertEquals(HealthCheckResponse.Status.UP, check.call().getStatus());
        check.markFatal();
        assertEquals(HealthCheckResponse.Status.DOWN, check.call().getStatus());
    }
}
