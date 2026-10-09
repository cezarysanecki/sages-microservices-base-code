package pl.sages.order.infrastructure.health;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Liveness;

@Liveness
@ApplicationScoped
public class OrderProcessHealthCheck implements HealthCheck {
    private final AtomicBoolean fatal = new AtomicBoolean();

    @Override
    public HealthCheckResponse call() {
        return HealthCheckResponse.named("order-process")
                .status(!fatal.get())
                .withData("fatal-state", fatal.get())
                .build();
    }

    void markFatal() {
        fatal.set(true);
    }
}
