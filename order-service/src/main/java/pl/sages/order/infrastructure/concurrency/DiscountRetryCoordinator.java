package pl.sages.order.infrastructure.concurrency;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.OptimisticLockException;
import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicLong;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.faulttolerance.Retry;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class DiscountRetryCoordinator {
    private final DiscountTransactions transactions;
    private final AtomicLong conflicts = new AtomicLong();

    @Retry(maxRetries = 5, delay = 0, jitter = 0, retryOn = RetryableConflict.class)
    public DiscountTransactions.Result increment(long id, BigDecimal points) {
        try {
            return transactions.optimistic(id, points, null);
        } catch (RuntimeException failure) {
            if (!optimisticConflict(failure)) {
                throw failure;
            }
            conflicts.incrementAndGet();
            throw new RetryableConflict(failure);
        }
    }

    public static class RetryableConflict extends RuntimeException {
        public RetryableConflict(Throwable cause) {
            super("Optimistic conflict; retry in a new transaction", cause);
        }
    }

    public long conflicts() {
        return conflicts.get();
    }

    public static boolean optimisticConflict(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof OptimisticLockException) {
                return true;
            }
        }
        return false;
    }
}
