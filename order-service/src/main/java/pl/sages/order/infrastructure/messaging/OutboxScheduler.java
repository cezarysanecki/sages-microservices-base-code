package pl.sages.order.infrastructure.messaging;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduler;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.RequiredArgsConstructor;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class OutboxScheduler {
    private final OutboxProcessor processor;
    private final Scheduler scheduler;
    private volatile boolean ready;

    // Default observer priority 2500 follows messaging initialization at priority 1000.
    void started(@Observes StartupEvent event) {
        ready = true;
    }

    void stopping(@Observes ShutdownEvent event) {
        ready = false;
        scheduler.pause();
    }

    @Scheduled(
            every = "${outbox.interval:1s}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    public void tick() {
        if (ready) {
            processor.process();
        }
    }
}
