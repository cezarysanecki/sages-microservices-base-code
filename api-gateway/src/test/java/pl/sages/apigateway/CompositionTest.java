package pl.sages.apigateway;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import java.time.Duration;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
class CompositionTest {
    @BeforeEach
    void reset() throws Exception {
        long end = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (GatewayFixture.productActive.get() > 0 && System.nanoTime() < end) {
            Thread.sleep(20);
        }
        Assertions.assertEquals(0, GatewayFixture.productActive.get());
        GatewayFixture.productCalls.set(0);
        GatewayFixture.productPeak.set(0);
    }

    @Test
    void combinesExactPricesAndDeduplicatesProductsWithinRequest() {
        RestAssured.get("/order-details/8001")
                .then()
                .statusCode(200)
                .body("partial", Matchers.equalTo(false))
                .body("orders[0].order.discount", Matchers.equalTo("10.00"))
                .body("orders[0].products[0].price", Matchers.equalTo("9007199254740993"))
                .body("orders[0].items[0].quantity.value", Matchers.equalTo(2));
        Assertions.assertEquals(1, GatewayFixture.productCalls.get());
    }

    @Test
    void parallelFanOutIsBounded() {
        RestAssured.get("/order-details/8002")
                .then()
                .statusCode(200)
                .body("orders[0].products.size()", Matchers.equalTo(12));
        Assertions.assertEquals(12, GatewayFixture.productCalls.get());
        Assertions.assertTrue(GatewayFixture.productPeak.get() > 1);
        Assertions.assertTrue(GatewayFixture.productPeak.get() <= 4);
    }

    @Test
    void failedProductKeepsOrderAndIsExplicitlyPartial() {
        RestAssured.get("/order-details/8003")
                .then()
                .statusCode(200)
                .body("partial", Matchers.equalTo(true))
                .body("orders[0].order.id", Matchers.equalTo(7))
                .body("orders[0].products[0].status", Matchers.equalTo("UNAVAILABLE"))
                .body("orders[0].products[0].price", Matchers.nullValue());
    }

    @Test
    void slowProductReturnsWithinCommonDeadline() {
        long start = System.nanoTime();
        RestAssured.get("/order-details/8004")
                .then()
                .statusCode(200)
                .body("partial", Matchers.equalTo(true));
        Assertions.assertTrue(System.nanoTime() - start < Duration.ofSeconds(3).toNanos());
    }

    @Test
    void emptyAndInvalidCustomers() {
        RestAssured.get("/order-details/8005")
                .then()
                .statusCode(200)
                .body("orders.size()", Matchers.equalTo(0))
                .body("partial", Matchers.equalTo(false));
        RestAssured.get("/order-details/0").then().statusCode(400);
    }
}
