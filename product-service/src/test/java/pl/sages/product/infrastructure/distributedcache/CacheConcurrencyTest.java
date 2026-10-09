package pl.sages.product.infrastructure.distributedcache;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hazelcast.map.IMap;
import jakarta.ws.rs.ServiceUnavailableException;
import java.lang.reflect.Proxy;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.Test;

class CacheConcurrencyTest {
    @Test
    void initializationContentionIsBoundedAndSubsequentReadWorks() throws Exception {
        var cache = new HazelcastPrices(new ObjectMapper(), true, "", "", 60, 100, false);
        var lockField = HazelcastPrices.class.getDeclaredField("clientLock");
        lockField.setAccessible(true);
        var lock = (ReentrantLock) lockField.get(cache);
        var pricesField = HazelcastPrices.class.getDeclaredField("prices");
        pricesField.setAccessible(true);
        pricesField.set(
                cache,
                Proxy.newProxyInstance(
                        IMap.class.getClassLoader(),
                        new Class<?>[] {IMap.class},
                        (proxy, method, args) -> CompletableFuture.completedFuture(null)));
        lock.lock();
        try {
            var failure = new AtomicReference<Throwable>();
            Thread thread =
                    Thread.ofVirtual()
                            .start(
                                    () -> {
                                        try {
                                            cache.get(1);
                                        } catch (Throwable problem) {
                                            failure.set(problem);
                                        }
                                    });
            thread.join(2000);
            assertFalse(
                    thread.isAlive(), "Cache access must not wait indefinitely for initialization");
            assertInstanceOf(ServiceUnavailableException.class, failure.get());
            assertEquals(1L, cache.stats().get("failures"));
            var interrupted = new AtomicBoolean();
            Thread waiter =
                    Thread.ofVirtual()
                            .start(
                                    () -> {
                                        Thread.currentThread().interrupt();
                                        assertThrows(
                                                ServiceUnavailableException.class,
                                                () -> cache.get(1));
                                        interrupted.set(Thread.currentThread().isInterrupted());
                                    });
            waiter.join(2000);
            assertTrue(interrupted.get());
        } finally {
            lock.unlock();
        }
        assertTrue(cache.get(1).isEmpty());
        assertEquals(1L, cache.stats().get("misses"));
    }
}
