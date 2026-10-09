package pl.sages.order;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@io.quarkus.test.common.QuarkusTestResource(pl.sages.order.support.BrokerTestResource.class)
@io.quarkus.test.common.QuarkusTestResource(pl.sages.order.support.KafkaTestResource.class)
@QuarkusTest
class OrderHttpTest {
    @Inject EntityManager entityManager;

    private long create() {
        return given().contentType("application/json")
                .body("{\"customerId\":1}")
                .post("/orders")
                .then()
                .statusCode(200)
                .extract()
                .as(Long.class);
    }

    private void add(
            long id, long product, int quantity, String price, String currency, int expected) {
        given().contentType("application/json")
                .body(
                        Map.of(
                                "productId",
                                product,
                                "quantity",
                                Map.of("value", quantity),
                                "price",
                                Map.of("value", price, "currency", currency)))
                .post("/orders/" + id + "/items")
                .then()
                .statusCode(expected);
    }

    @Test
    void persistsOrderAndDiscountAndDeletesOrphanedItems() {
        long id = create();
        add(id, 1001, 2, "5000", "USD", 200);
        add(id, 1002, 1, "1000", "USD", 200);
        given().contentType("application/json")
                .body("{\"discountPercentage\":10.0}")
                .post("/orders/" + id + "/apply-discount")
                .then()
                .statusCode(200)
                .body(equalTo("true"));
        given().get("/orders/" + id)
                .then()
                .statusCode(200)
                .body("items.size()", equalTo(2))
                .body("order.subtotalPrice", equalTo("11000"))
                .body("order.totalPrice", equalTo("9900"))
                .body("order.discount", equalTo("10.00"));
        given().delete("/orders/" + id + "/items/1001")
                .then()
                .statusCode(200)
                .body(equalTo("true"));
        given().delete("/orders/" + id + "/items/1001")
                .then()
                .statusCode(200)
                .body(equalTo("false"));
        given().delete("/orders/" + id + "/items/1002").then().statusCode(200);
        given().get("/orders/" + id)
                .then()
                .statusCode(200)
                .body("items.size()", equalTo(0))
                .body("order.totalPrice", equalTo("0"))
                .body("order.discount", equalTo("0.00"));
        Long rows =
                QuarkusTransaction.requiringNew()
                        .call(
                                () ->
                                        ((Number)
                                                        entityManager
                                                                .createNativeQuery(
                                                                        "select count(*) from"
                                                                            + " order_items where"
                                                                            + " order_id = :id")
                                                                .setParameter("id", id)
                                                                .getSingleResult())
                                                .longValue());
        assertTrue(rows == 0);
        add(id, 1003, 1, "1000", "PLN", 200);
    }

    @Test
    void rejectsCurrencyMixAndOverflowWithoutChangingPersistedState() {
        long id = create();
        add(id, 1001, 1, "9007199254740993", "USD", 200);
        add(id, 1002, 1, "1000", "PLN", 400);
        add(id, 1001, 1, "1000", "PLN", 400);
        add(id, 1002, 2, Long.toString(Long.MAX_VALUE), "USD", 400);
        given().get("/orders/" + id)
                .then()
                .statusCode(200)
                .body("items.size()", equalTo(1))
                .body("items[0].price.value", equalTo("9007199254740993"))
                .body("order.subtotalPrice", equalTo("9007199254740993"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "{\"customerId\":0}", "{\"customerId\":-1}", "{broken"})
    void invalidCreationIs400(String body) {
        given().contentType("application/json").body(body).post("/orders").then().statusCode(400);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "{}",
                "{\"discountPercentage\":101}",
                "{\"discountPercentage\":-1}",
                "{\"discountPercentage\":0.001}"
            })
    void invalidDiscountDoesNotChangeOrder(String body) {
        long id = create();
        add(id, 1, 1, "101", "USD", 200);
        given().contentType("application/json")
                .body(body)
                .post("/orders/" + id + "/apply-discount")
                .then()
                .statusCode(400);
        given().get("/orders/" + id)
                .then()
                .statusCode(200)
                .body("order.totalPrice", equalTo("101"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "{}",
                "{\"productId\":1,\"quantity\":{\"value\":0},\"price\":{\"value\":\"1\",\"currency\":\"USD\"}}",
                "{\"productId\":1,\"quantity\":{\"value\":1},\"price\":{\"value\":\"-1\",\"currency\":\"USD\"}}"
            })
    void invalidItemDoesNotChangeOrder(String body) {
        long id = create();
        given().contentType("application/json")
                .body(body)
                .post("/orders/" + id + "/items")
                .then()
                .statusCode(400);
        given().get("/orders/" + id).then().statusCode(200).body("items.size()", equalTo(0));
    }

    @Test
    void missingOrderIs404ForReadsAndMutations() {
        long missing = Long.MAX_VALUE;
        given().get("/orders/" + missing).then().statusCode(404);
        add(missing, 1, 1, "1000", "USD", 404);
        given().delete("/orders/" + missing + "/items/1").then().statusCode(404);
        given().contentType("application/json")
                .body("{\"discountPercentage\":10}")
                .post("/orders/" + missing + "/apply-discount")
                .then()
                .statusCode(404);
    }

    @Test
    void physicalSchemaUsesSnakeCaseAndEmbeddedExactDiscount() {
        List<?> columns =
                QuarkusTransaction.requiringNew()
                        .call(
                                () ->
                                        entityManager
                                                .createNativeQuery(
                                                        "select column_name from"
                                                            + " information_schema.columns where"
                                                            + " table_name = 'orders'")
                                                .getResultList());
        assertTrue(columns.containsAll(List.of("id", "customer_id", "order_date", "discount")));
        List<?> itemColumns =
                QuarkusTransaction.requiringNew()
                        .call(
                                () ->
                                        entityManager
                                                .createNativeQuery(
                                                        "select column_name from"
                                                            + " information_schema.columns where"
                                                            + " table_name = 'order_items'")
                                                .getResultList());
        assertTrue(
                itemColumns.containsAll(
                        List.of("order_id", "product_id", "quantity", "price", "currency")));
    }

    @Test
    void customerOrdersUseInitializedItemsAndExactTransportValues() {
        long customer = 810020;
        long id =
                given().contentType("application/json")
                        .body(Map.of("customerId", customer))
                        .post("/orders")
                        .then()
                        .statusCode(200)
                        .extract()
                        .as(Long.class);
        add(id, 1001, 2, "9007199254740993", "PLN", 200);
        given().get("/orders/customer/" + customer)
                .then()
                .statusCode(200)
                .body("size()", equalTo(1))
                .body("[0].order.customerId", equalTo((int) customer))
                .body("[0].items[0].price.value", equalTo("9007199254740993"));
        given().get("/orders/customer/810021").then().statusCode(200).body("size()", equalTo(0));
        given().get("/orders/customer/0").then().statusCode(400);
    }
}
