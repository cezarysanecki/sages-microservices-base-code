package pl.sages.apigateway.reporting;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.ServiceUnavailableException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReportingConcurrencyTest {
    @TempDir Path directory;

    @Test
    void allOperationsRejectContentionAndFailureReleasesLock() throws Exception {
        var snapshot =
                new ReportingSnapshot(
                        new ObjectMapper(), "", "", "", "", "", directory.toString(), false, false);
        var field = ReportingSnapshot.class.getDeclaredField("snapshotLock");
        field.setAccessible(true);
        var lock = (ReentrantLock) field.get(snapshot);
        lock.lock();
        try {
            for (int operation = 0; operation < 3; operation++) {
                final int selected = operation;
                var failure = new AtomicReference<Throwable>();
                Thread thread =
                        Thread.ofVirtual()
                                .start(
                                        () -> {
                                            try {
                                                if (selected == 0) snapshot.refresh();
                                                else if (selected == 1) snapshot.report();
                                                else snapshot.compare();
                                            } catch (Throwable problem) {
                                                failure.set(problem);
                                            }
                                        });
                assertTimeout(Duration.ofSeconds(3), () -> thread.join(2500));
                assertFalse(thread.isAlive());
                assertInstanceOf(ServiceUnavailableException.class, failure.get());
                assertEquals("Reporting snapshot busy", failure.get().getMessage());
            }
            var interrupted = new AtomicBoolean();
            Thread thread =
                    Thread.ofVirtual()
                            .start(
                                    () -> {
                                        Thread.currentThread().interrupt();
                                        assertThrows(
                                                ServiceUnavailableException.class,
                                                snapshot::refresh);
                                        interrupted.set(Thread.currentThread().isInterrupted());
                                    });
            thread.join(2000);
            assertTrue(interrupted.get());
        } finally {
            lock.unlock();
        }
        assertThrows(ServiceUnavailableException.class, snapshot::report);
        var acquired = new AtomicBoolean();
        Thread thread =
                Thread.ofVirtual()
                        .start(
                                () -> {
                                    acquired.set(lock.tryLock());
                                    if (acquired.get()) lock.unlock();
                                });
        thread.join(2000);
        assertTrue(acquired.get(), "Failed refresh/report must release all reentrant acquisitions");
    }
}
