package pl.sages.payment;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import pl.sages.payment.infrastructure.messaging.ConsumptionLog;

class ConsumptionLogTest {
    @Test
    void keepsLastHundredRecordsAndReturnsImmutableSnapshot() {
        var log = new ConsumptionLog("payments-1");
        for (int offset = 0; offset < 150; offset++) {
            log.record("message-" + offset, "order-1", 0, offset);
        }
        var snapshot = log.recent();
        assertEquals(100, snapshot.size());
        assertEquals(50, snapshot.getFirst().offset());
        assertEquals(149, snapshot.getLast().offset());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.clear());
        log.record("new", "order-1", 0, 150);
        assertEquals(149, snapshot.getLast().offset());
    }

    @Test
    void concurrentWritersAndSnapshotsStayBoundedWithoutWaitingForAReader() throws Exception {
        var log = new ConsumptionLog("payments-1");
        var start = new CountDownLatch(1);
        var writers = new CompletableFuture<?>[4];
        for (int partition = 0; partition < writers.length; partition++) {
            int assigned = partition;
            writers[partition] =
                    CompletableFuture.runAsync(
                            () -> {
                                try {
                                    start.await();
                                    for (int offset = 0; offset < 150; offset++) {
                                        log.record(
                                                assigned + "-" + offset,
                                                "order-" + assigned,
                                                assigned,
                                                offset);
                                        assertTrue(log.recent().size() <= 100);
                                    }
                                } catch (InterruptedException interrupted) {
                                    Thread.currentThread().interrupt();
                                    throw new IllegalStateException(interrupted);
                                }
                            });
        }
        start.countDown();
        CompletableFuture.allOf(writers).get(10, TimeUnit.SECONDS);
        log.record("last", "order-last", 0, 999);
        assertEquals(100, log.recent().size());
        assertEquals("last", log.recent().getLast().messageId());
    }
}
