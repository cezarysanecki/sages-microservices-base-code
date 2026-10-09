package pl.sages.order.infrastructure.limits;

import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

public class ConcurrencyLimiter {
    private final Semaphore semaphore;

    public ConcurrencyLimiter(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("Limit must be positive");
        }
        semaphore = new Semaphore(limit);
    }

    public <R> R limit(Supplier<R> task) {
        if (!semaphore.tryAcquire()) {
            throw new IllegalStateException("Too many concurrent operations");
        }
        try {
            return task.get();
        } finally {
            semaphore.release();
        }
    }
}
