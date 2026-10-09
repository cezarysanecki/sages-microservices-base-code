package pl.sages.order.infrastructure.health;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Startup;

@Startup
@ApplicationScoped
public class OrderStartupHealthCheck implements HealthCheck {
    private final AtomicBoolean started = new AtomicBoolean();

    void started(@Observes StartupEvent event) {
        started.set(true);
    }

    @Override
    public HealthCheckResponse call() {
        return HealthCheckResponse.named("order-startup").status(started.get()).build();
    }
}
