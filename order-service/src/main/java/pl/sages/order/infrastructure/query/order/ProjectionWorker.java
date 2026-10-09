package pl.sages.order.infrastructure.query.order;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class ProjectionWorker {
    private final ProjectionStore store;
    private final AtomicBoolean enabled;

    public ProjectionWorker(
            ProjectionStore store,
            @ConfigProperty(name = "order.projection.enabled", defaultValue = "true")
                    boolean enabled) {
        this.store = store;
        this.enabled = new AtomicBoolean(enabled);
    }

    @Scheduled(every = "PT0.2S", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        if (enabled.get()) {
            store.drain();
        }
    }

    public void enabled(boolean value) {
        enabled.set(value);
    }
}
