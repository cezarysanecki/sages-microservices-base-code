package pl.sages.order;

import static org.junit.jupiter.api.Assertions.*;

import io.smallrye.mutiny.Uni;
import io.smallrye.reactive.messaging.kafka.transactions.KafkaTransactions;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import pl.sages.order.infrastructure.messaging.KafkaPlacedPublisher;

class KafkaPublisherConcurrencyTest {
    @Test
    void contendingCallTimesOutWithoutStartingAnotherTransactionAndCanRetry() throws Exception {
        var transaction = new CompletableFuture<Void>();
        var entered = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var publisher = publisher(transaction, entered, calls);
        var failure = new AtomicReference<Throwable>();
        Thread owner = Thread.ofVirtual().start(() -> run(publisher, failure));
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            assertTimeout(
                    Duration.ofSeconds(3),
                    () -> {
                        var timeout =
                                assertThrows(
                                        IllegalStateException.class,
                                        () -> publisher.publish("two", "{}"));
                        assertTrue(timeout.getMessage().contains("Timed out"));
                    });
            assertEquals(1, calls.get());
        } finally {
            transaction.complete(null);
            owner.join(3000);
        }
        assertFalse(owner.isAlive());
        assertNull(failure.get());
        publisher.publish("retry", "{}");
        assertEquals(2, calls.get());
    }

    @Test
    void interruptionDoesNotStartATransactionAndRestoresInterruptFlag() throws Exception {
        var transaction = new CompletableFuture<Void>();
        var entered = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var publisher = publisher(transaction, entered, calls);
        var ownerFailure = new AtomicReference<Throwable>();
        var waiterFailure = new AtomicReference<Throwable>();
        var interrupted = new AtomicBoolean();
        var waiting = new CountDownLatch(1);
        Thread owner = Thread.ofVirtual().start(() -> run(publisher, ownerFailure));
        Thread waiter = null;
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            waiter =
                    Thread.ofVirtual()
                            .start(
                                    () -> {
                                        waiting.countDown();
                                        run(publisher, waiterFailure);
                                        interrupted.set(Thread.currentThread().isInterrupted());
                                    });
            assertTrue(waiting.await(2, TimeUnit.SECONDS));
            waiter.interrupt();
            waiter.join(2000);
            assertFalse(waiter.isAlive());
            assertInstanceOf(InterruptedException.class, waiterFailure.get().getCause());
            assertTrue(interrupted.get());
            assertEquals(1, calls.get());
        } finally {
            transaction.complete(null);
            owner.join(3000);
            if (waiter != null) waiter.join(2000);
        }
        assertNull(ownerFailure.get());
        publisher.publish("retry", "{}");
        assertEquals(2, calls.get());
    }

    @Test
    void failedTransactionReleasesLock() {
        var transaction = new CompletableFuture<Void>();
        transaction.completeExceptionally(new IllegalArgumentException("broker failed"));
        var calls = new AtomicInteger();
        var publisher = publisher(transaction, new CountDownLatch(1), calls);
        assertThrows(IllegalArgumentException.class, () -> publisher.publish("failed", "{}"));
        publisher.publish("retry", "{}");
        assertEquals(2, calls.get());
    }

    private static void run(KafkaPlacedPublisher publisher, AtomicReference<Throwable> failure) {
        try {
            publisher.publish("one", "{}");
        } catch (Throwable problem) {
            failure.set(problem);
        }
    }

    @SuppressWarnings("unchecked")
    private static KafkaPlacedPublisher publisher(
            CompletableFuture<Void> transaction, CountDownLatch entered, AtomicInteger calls) {
        var transactions =
                (KafkaTransactions<String>)
                        Proxy.newProxyInstance(
                                KafkaTransactions.class.getClassLoader(),
                                new Class<?>[] {KafkaTransactions.class},
                                (proxy, method, arguments) -> {
                                    if (!method.getName().equals("withTransaction")) {
                                        throw new AssertionError(
                                                "Unexpected call: " + method.getName());
                                    }
                                    if (calls.incrementAndGet() == 1) {
                                        entered.countDown();
                                        return Uni.createFrom().completionStage(transaction);
                                    }
                                    return Uni.createFrom().voidItem();
                                });
        return new KafkaPlacedPublisher(transactions);
    }
}
