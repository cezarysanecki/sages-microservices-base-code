package pl.sages.order;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import pl.sages.order.domain.eventorder.OrderEvent;
import pl.sages.order.domain.eventorder.OrderEventStore;
import pl.sages.order.domain.order.Discount;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;

@QuarkusTest
class EventSourcingTest {
    @Inject OrderEventStore store;
    @Inject EntityManager em;

    @Test
    void exactReplaySnapshotsAndCorruptSnapshotFallbackAgreeWithoutMutatingHistory() {
        long id = store.create(42).orderId();
        store.append(
                id,
                1,
                new OrderEvent.ItemAdded(1, new Quantity(2), new Price(9007199254740993L, "USD")));
        store.append(id, 2, new OrderEvent.DiscountApplied(Discount.of("12.50")));
        var before = store.load(id, true);
        assertEquals(3, before.replayedEvents());
        assertEquals(15762598695796738L, before.state().total().value()); // HALF_UP from .75
        store.snapshot(before.state());
        assertEquals(0, store.load(id, false).replayedEvents());
        store.append(id, 3, new OrderEvent.ItemAdded(2, new Quantity(1), new Price(101, "USD")));
        store.append(id, 4, new OrderEvent.Placed());
        var snapshot = store.load(id, false);
        var full = store.load(id, true);
        assertTrue(snapshot.snapshotUsed());
        assertEquals(2, snapshot.replayedEvents());
        assertEquals(full.state(), snapshot.state());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.state().items().clear());
        assertThrows(
                IllegalArgumentException.class,
                () -> store.append(id, 5, new OrderEvent.DiscountApplied(Discount.NONE)));
        assertEquals(5, store.load(id, true).state().version());
        QuarkusTransaction.requiringNew()
                .run(
                        () ->
                                em.createNativeQuery(
                                                "UPDATE event_order_snapshot SET checksum='corrupt'"
                                                        + " WHERE order_id=:id")
                                        .setParameter("id", id)
                                        .executeUpdate());
        var fallback = store.load(id, false);
        assertFalse(fallback.snapshotUsed());
        assertEquals(5, fallback.replayedEvents());
        assertEquals(full.state(), fallback.state());
        QuarkusTransaction.requiringNew()
                .run(
                        () ->
                                em.createNativeQuery(
                                                "UPDATE stored_order_event SET schema_version=2"
                                                    + " WHERE order_id=:id AND stream_version=2")
                                        .setParameter("id", id)
                                        .executeUpdate());
        assertThrows(IllegalStateException.class, () -> store.load(id, true));
    }

    @Test
    void sameExpectedVersionAllowsOnlyOneWriterAndRollbackRestoresHeadAndEventCount()
            throws Exception {
        long id = store.create(43).orderId();
        var event = new OrderEvent.ItemAdded(1, new Quantity(1), new Price(101, "PLN"));
        assertThrows(
                IllegalStateException.class,
                () ->
                        QuarkusTransaction.requiringNew()
                                .run(
                                        () -> {
                                            store.append(id, 1, event);
                                            throw new IllegalStateException(
                                                    "Rollback after insert");
                                        }));
        assertEquals(1, store.load(id, true).replayedEvents());
        assertEquals(0L, subtypeCount("order_item_added_event", id));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var tasks = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < 2; i++) {
                tasks.add(
                        pool.submit(
                                () -> {
                                    start.await();
                                    try {
                                        store.append(id, 1, event);
                                        return true;
                                    } catch (OrderEventStore.Conflict expected) {
                                        return false;
                                    }
                                }));
            }
            start.countDown();
            int successes = 0;
            for (var task : tasks) {
                if (task.get(10, TimeUnit.SECONDS)) {
                    successes++;
                }
            }
            assertEquals(1, successes);
        }
        assertEquals(2, store.load(id, true).replayedEvents());
        assertEquals(1L, subtypeCount("order_item_added_event", id));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        store.append(
                                id,
                                2,
                                new OrderEvent.ItemAdded(2, new Quantity(1), new Price(1, "USD"))));
        assertEquals(2, store.load(id, true).state().version());
        store.append(id, 2, new OrderEvent.DiscountApplied(Discount.of("50")));
        assertEquals(51, store.load(id, true).state().total().value());
    }

    @Test
    void httpVersionsAndValidationMakeConflictsVisible() {
        long id =
                given().contentType("application/json")
                        .body("{\"customerId\":44}")
                        .post("/v2/orders")
                        .then()
                        .statusCode(201)
                        .header("ETag", equalTo("\"1\""))
                        .extract()
                        .jsonPath()
                        .getLong("orderId");
        String item =
                "{\"productId\":1,\"quantity\":{\"value\":1},\"price\":{\"value\":\"9007199254740993\",\"currency\":\"USD\"}}";
        given().contentType("application/json")
                .body(item)
                .post("/v2/orders/" + id + "/items")
                .then()
                .statusCode(428);
        given().contentType("application/json")
                .header("If-Match", "W/\"1\"")
                .body(item)
                .post("/v2/orders/" + id + "/items")
                .then()
                .statusCode(400);
        given().contentType("application/json")
                .header("If-Match", "\"1\"")
                .body(item)
                .post("/v2/orders/" + id + "/items")
                .then()
                .statusCode(200)
                .header("ETag", equalTo("\"2\""));
        given().contentType("application/json")
                .header("If-Match", "\"1\"")
                .body(item)
                .post("/v2/orders/" + id + "/items")
                .then()
                .statusCode(409);
        given().get("/v2/orders/" + id)
                .then()
                .statusCode(200)
                .body("total.value", equalTo("9007199254740993"));
        given().post("/v2/orders/" + id + "/snapshot").then().statusCode(204);
        given().get("/v2/orders/" + id + "/replay")
                .then()
                .statusCode(200)
                .body("snapshotUsed", equalTo(true))
                .body("replayedEvents", equalTo(0));
        given().get("/v2/orders/9223372036854775807").then().statusCode(404);
        given().contentType("application/json")
                .header("If-Match", "\"2\"")
                .body("\"50.00\"")
                .post("/v2/orders/" + id + "/discount")
                .then()
                .statusCode(200)
                .header("ETag", equalTo("\"3\""));
        given().get("/v2/orders/" + id)
                .then()
                .statusCode(200)
                .body("total.value", equalTo("4503599627370497"));
        given().header("If-Match", "\"3\"")
                .put("/v2/orders/" + id + "/place")
                .then()
                .statusCode(200);
        given().contentType("application/json")
                .header("If-Match", "\"4\"")
                .body("\"10\"")
                .post("/v2/orders/" + id + "/discount")
                .then()
                .statusCode(400);
    }

    @Test
    void joinedEntitiesStoreTypedEventDataInSeparateTables() {
        long id = store.create(42).orderId();
        store.append(
                id,
                1,
                new OrderEvent.ItemAdded(7, new Quantity(2), new Price(9007199254740993L, "USD")));
        store.append(id, 2, new OrderEvent.DiscountApplied(Discount.of("12.50")));
        store.append(id, 3, new OrderEvent.Placed());
        assertEquals(4, store.load(id, true).replayedEvents());
        for (String table :
                new String[] {
                    "order_created_event", "order_item_added_event",
                    "order_discount_applied_event", "order_placed_event"
                }) {
            assertEquals(1L, subtypeCount(table, id), table);
        }
        Object[] item =
                (Object[])
                        em.createNativeQuery(
                                        "select e.product_id, e.quantity, e.price, e.currency from"
                                            + " order_item_added_event e join stored_order_event m"
                                            + " on e.event_id=m.event_id where m.order_id=:id")
                                .setParameter("id", id)
                                .getSingleResult();
        assertEquals(7L, ((Number) item[0]).longValue());
        assertEquals(2, ((Number) item[1]).intValue());
        assertEquals(9007199254740993L, ((Number) item[2]).longValue());
        assertEquals("USD", item[3]);
        Number payloadColumns =
                (Number)
                        em.createNativeQuery(
                                        "select count(*) from information_schema.columns where"
                                                + " table_schema='public' and"
                                                + " table_name='stored_order_event' and"
                                                + " column_name='payload'")
                                .getSingleResult();
        assertEquals(0, payloadColumns.intValue());
        var types =
                em.createQuery(
                                "select type(e) from StoredOrderEvent e where e.orderId=:id order"
                                        + " by e.version",
                                Class.class)
                        .setParameter("id", id)
                        .getResultList();
        assertEquals(
                List.of(
                        "StoredOrderCreated",
                        "StoredOrderItemAdded",
                        "StoredOrderDiscountApplied",
                        "StoredOrderPlaced"),
                types.stream().map(Class::getSimpleName).toList());
    }

    private long subtypeCount(String table, long id) {
        return ((Number)
                        em.createNativeQuery(
                                        "select count(*) from "
                                                + table
                                                + " e join stored_order_event m on"
                                                + " e.event_id=m.event_id where m.order_id=:id")
                                .setParameter("id", id)
                                .getSingleResult())
                .longValue();
    }
}
