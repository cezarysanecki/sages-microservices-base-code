package pl.sages.order;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agroal.api.AgroalDataSource;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import pl.sages.order.domain.order.OrderChangeRecorder;
import pl.sages.order.domain.order.OrderId;
import pl.sages.order.domain.order.OrderRepository;
import pl.sages.order.domain.order.OrderService;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;
import pl.sages.order.infrastructure.concurrency.DiscountRetryCoordinator;
import pl.sages.order.infrastructure.concurrency.DiscountTransactions;

@QuarkusTest
class ConcurrencyTest {
    @Inject OrderRepository orders;
    @Inject OrderService service;
    @Inject OrderChangeRecorder changes;
    @Inject DiscountTransactions transactions;
    @Inject DiscountRetryCoordinator retry;
    @Inject AgroalDataSource db;
    @Inject ObjectMapper json;

    private OrderId fixture() {
        var id = service.createOrder(220001L);
        service.addItem(id, 1001L, new Quantity(1), new Price(100, "PLN"));
        assertEquals(new BigDecimal("0.00"), discount(id));
        return id;
    }

    private BigDecimal discount(OrderId id) {
        return QuarkusTransaction.requiringNew()
                .call(() -> orders.findOne(id).orElseThrow().getDiscount().percentage());
    }

    @Test
    void unversionedReadModifyWriteDeterministicallyLosesTenPoints() throws Exception {
        var id = fixture();
        var loaded = new CyclicBarrier(2);
        var committed = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first =
                    executor.submit(
                            () -> {
                                try {
                                    unversioned(id, 10, loaded, null);
                                } finally {
                                    committed.countDown();
                                }
                            });
            var second = executor.submit(() -> unversioned(id, 15, loaded, committed));
            first.get(8, TimeUnit.SECONDS);
            second.get(8, TimeUnit.SECONDS);
        }
        assertEquals(new BigDecimal("15.00"), discount(id));
    }

    private void unversioned(
            OrderId id, int points, CyclicBarrier loaded, CountDownLatch firstCommitted) {
        // This intentionally reproduces the old SQL without a version predicate.
        try (Connection connection = db.getConnection()) {
            connection.setAutoCommit(false);
            BigDecimal initial;
            try (var read = connection.prepareStatement("SELECT discount FROM orders WHERE id=?")) {
                read.setLong(1, id.id());
                try (var rows = read.executeQuery()) {
                    assertTrue(rows.next());
                    initial = rows.getBigDecimal(1);
                }
            }
            loaded.await(5, TimeUnit.SECONDS);
            if (firstCommitted != null) {
                await(firstCommitted);
            }
            try (var write =
                    connection.prepareStatement("UPDATE orders SET discount=? WHERE id=?")) {
                write.setBigDecimal(1, initial.add(BigDecimal.valueOf(points)));
                write.setLong(2, id.id());
                write.executeUpdate();
            }
            connection.commit();
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    @Test
    void optimisticStaleCommitFailsAndFreshTransactionRetryReachesTwentyFive() throws Exception {
        var id = fixture();
        var loaded = new CyclicBarrier(2);
        var committed = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first =
                    executor.submit(
                            () -> {
                                try {
                                    QuarkusTransaction.requiringNew()
                                            .run(
                                                    () -> {
                                                        var order =
                                                                orders.findOne(id).orElseThrow();
                                                        await(loaded);
                                                        order.increaseDiscountBy(BigDecimal.TEN);
                                                        changes.changed(id);
                                                    });
                                } finally {
                                    committed.countDown();
                                }
                            });
            var second =
                    executor.submit(
                            () ->
                                    QuarkusTransaction.requiringNew()
                                            .run(
                                                    () -> {
                                                        var stale =
                                                                orders.findOne(id).orElseThrow();
                                                        await(loaded);
                                                        await(committed);
                                                        stale.increaseDiscountBy(
                                                                new BigDecimal("15"));
                                                        changes.changed(id);
                                                    }));
            first.get(8, TimeUnit.SECONDS);
            ExecutionException rejected =
                    assertThrows(ExecutionException.class, () -> second.get(8, TimeUnit.SECONDS));
            assertTrue(DiscountRetryCoordinator.optimisticConflict(rejected), rejected.toString());
        }
        assertEquals(new BigDecimal("10.00"), discount(id));
        assertEquals("25.00", retry.increment(id.id(), new BigDecimal("15")).discount());
    }

    @Test
    void staleHttpVersionIs409RatherThanOverwritingDiscount() {
        var id = fixture();
        long version =
                given().get("/orders/" + id.id())
                        .then()
                        .statusCode(200)
                        .extract()
                        .jsonPath()
                        .getLong("order.version");
        given().contentType("application/json")
                .body(
                        Map.of(
                                "percentagePoints",
                                10,
                                "mode",
                                "OPTIMISTIC",
                                "expectedVersion",
                                version))
                .post("/orders/" + id.id() + "/discount-increments")
                .then()
                .statusCode(200);
        given().contentType("application/json")
                .body(
                        Map.of(
                                "percentagePoints",
                                15,
                                "mode",
                                "OPTIMISTIC",
                                "expectedVersion",
                                version))
                .post("/orders/" + id.id() + "/discount-increments")
                .then()
                .statusCode(409);
        assertEquals(new BigDecimal("10.00"), discount(id));
        given().contentType("application/json")
                .body(Map.of("percentagePoints", 15, "mode", "RETRY"))
                .post("/orders/" + id.id() + "/discount-increments")
                .then()
                .statusCode(200);
        assertEquals(new BigDecimal("25.00"), discount(id));
    }

    @Test
    void pessimisticReaderWaitsForActualDatabaseLockAndThenReadsTen() throws Exception {
        var id = fixture();
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first =
                    executor.submit(
                            () ->
                                    QuarkusTransaction.requiringNew()
                                            .run(
                                                    () -> {
                                                        var order =
                                                                orders.findOneForUpdate(id)
                                                                        .orElseThrow();
                                                        locked.countDown();
                                                        await(release);
                                                        order.increaseDiscountBy(BigDecimal.TEN);
                                                        changes.changed(id);
                                                    }));
            await(locked);
            var second =
                    executor.submit(
                            () -> transactions.pessimistic(id.id(), new BigDecimal("15"), 2000));
            try {
                awaitDatabaseLock();
                assertThrows(TimeoutException.class, () -> second.get(50, TimeUnit.MILLISECONDS));
            } finally {
                release.countDown();
            }
            first.get(5, TimeUnit.SECONDS);
            assertEquals("25.00", second.get(5, TimeUnit.SECONDS).discount());
        }
        assertEquals(new BigDecimal("25.00"), discount(id));
    }

    @Test
    void pessimisticTimeoutIsBounded409AndDoesNotLeakTheLock() throws Exception {
        var id = fixture();
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first =
                    executor.submit(
                            () ->
                                    QuarkusTransaction.requiringNew()
                                            .run(
                                                    () -> {
                                                        var order =
                                                                orders.findOneForUpdate(id)
                                                                        .orElseThrow();
                                                        locked.countDown();
                                                        await(release);
                                                        order.increaseDiscountBy(BigDecimal.TEN);
                                                        changes.changed(id);
                                                    }));
            await(locked);
            long start = System.nanoTime();
            try {
                given().contentType("application/json")
                        .body(
                                Map.of(
                                        "percentagePoints",
                                        15,
                                        "mode",
                                        "PESSIMISTIC",
                                        "lockTimeoutMillis",
                                        100))
                        .post("/orders/" + id.id() + "/discount-increments")
                        .then()
                        .statusCode(409);
                assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(3));
            } finally {
                release.countDown();
            }
            first.get(5, TimeUnit.SECONDS);
        }
        assertEquals(
                "25.00", transactions.pessimistic(id.id(), new BigDecimal("15"), 200).discount());
    }

    private void awaitDatabaseLock() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        try (var connection = db.getConnection();
                var query =
                        connection.prepareStatement(
                                "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type='Lock'"
                                        + " AND query ILIKE '%orders%'")) {
            while (System.nanoTime() < deadline) {
                try (var rows = query.executeQuery()) {
                    rows.next();
                    if (rows.getInt(1) > 0) {
                        return;
                    }
                }
                Thread.sleep(10);
            }
        }
        fail("The second transaction did not reach a PostgreSQL lock wait");
    }

    @Test
    void measuresContentionWithoutAssertingOneStrategyIsAlwaysFaster() throws Exception {
        var optimistic = measure(true);
        var pessimistic = measure(false);
        Files.createDirectories(Path.of("target", "concurrency"));
        Files.writeString(
                Path.of("target", "concurrency", "comparison.json"),
                json.writerWithDefaultPrettyPrinter()
                        .writeValueAsString(
                                Map.of("optimistic", optimistic, "pessimistic", pessimistic)));
    }

    private Map<String, Object> measure(boolean optimistic) throws Exception {
        var id = fixture();
        var start = new CountDownLatch(1);
        long conflictsBefore = retry.conflicts();
        var times = new ArrayList<Long>();
        int failures = 0;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<Future<Long>>();
            for (int i = 0; i < 8; i++) {
                futures.add(
                        executor.submit(
                                () -> {
                                    await(start);
                                    long began = System.nanoTime();
                                    if (optimistic) {
                                        retry.increment(id.id(), BigDecimal.ONE);
                                    } else {
                                        transactions.pessimistic(id.id(), BigDecimal.ONE, 2000);
                                    }
                                    return (System.nanoTime() - began) / 1_000_000;
                                }));
            }
            start.countDown();
            for (var future : futures) {
                try {
                    times.add(future.get(8, TimeUnit.SECONDS));
                } catch (ExecutionException conflict) {
                    assertTrue(
                            optimistic && DiscountRetryCoordinator.optimisticConflict(conflict),
                            conflict.toString());
                    failures++;
                }
            }
        }
        assertEquals(BigDecimal.valueOf(times.size()).setScale(2), discount(id));
        times.sort(Long::compareTo);
        return Map.of(
                "operations",
                8,
                "successes",
                times.size(),
                "rejected",
                failures,
                "conflicts",
                retry.conflicts() - conflictsBefore,
                "p95Ms",
                times.get(Math.max(0, (int) Math.ceil(times.size() * 0.95) - 1)));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(failure);
        }
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(5, TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }
}
