package pl.sages.product.infrastructure.limits;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.concurrent.atomic.AtomicInteger;
import org.eclipse.microprofile.faulttolerance.Bulkhead;

@ApplicationScoped
public class BulkheadWork {
    private final AtomicInteger active = new AtomicInteger();
    private final AtomicInteger maximum = new AtomicInteger();

    @Bulkhead(2)
    public void work(boolean fail) {
        int concurrent = active.incrementAndGet();
        maximum.accumulateAndGet(concurrent, Math::max);
        try {
            Thread.sleep(500);
            if (fail) {
                throw new IllegalStateException("Controlled work failure");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", interrupted);
        } finally {
            active.decrementAndGet();
        }
    }

    public int active() {
        return active.get();
    }

    public int maximum() {
        return maximum.get();
    }
}
