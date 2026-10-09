package pl.sages.product.infrastructure.distributedcache;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;
import jakarta.transaction.TransactionSynchronizationRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
@Slf4j
public class PriceInvalidation {
    private final HazelcastPrices cache;
    private final TransactionSynchronizationRegistry transactions;

    public void afterCommit(long id) {
        if (!cache.enabled()) {
            return;
        }
        transactions.registerInterposedSynchronization(
                new Synchronization() {
                    public void beforeCompletion() {}

                    public void afterCompletion(int status) {
                        if (status == Status.STATUS_COMMITTED) {
                            try {
                                cache.invalidate(id);
                            } catch (RuntimeException failure) {
                                log.warn(
                                        "Product {} committed; cache invalidation failed, TTL"
                                                + " bounds stale prices",
                                        id);
                            }
                        }
                    }
                });
    }
}
