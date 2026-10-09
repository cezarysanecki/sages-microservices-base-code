package pl.sages.order.infrastructure.messaging;

import io.smallrye.mutiny.Uni;
import io.smallrye.reactive.messaging.kafka.KafkaRecord;
import io.smallrye.reactive.messaging.kafka.transactions.KafkaTransactions;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.eclipse.microprofile.reactive.messaging.Channel;

@ApplicationScoped
public class KafkaPlacedPublisher {
    private static final Duration LOCK_TIMEOUT = Duration.ofSeconds(1);
    private final ReentrantLock publicationLock = new ReentrantLock(true);
    private final KafkaTransactions<String> transactions;

    @Inject
    public KafkaPlacedPublisher(
            @Channel("orders-placed-out") KafkaTransactions<String> transactions) {
        this.transactions = transactions;
    }

    public void publish(String key, String payload) {
        boolean acquired;
        try {
            acquired = publicationLock.tryLock(LOCK_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Interrupted while waiting to publish an order", failure);
        }
        if (!acquired) {
            throw new IllegalStateException("Timed out waiting to publish an order");
        }
        try {
            transactions
                    .withTransaction(
                            emitter -> {
                                emitter.send(KafkaRecord.of(key, payload));
                                return Uni.createFrom().voidItem();
                            })
                    .await()
                    .atMost(Duration.ofSeconds(8));
        } finally {
            publicationLock.unlock();
        }
    }
}
