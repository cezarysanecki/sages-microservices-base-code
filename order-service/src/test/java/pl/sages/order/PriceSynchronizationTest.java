package pl.sages.order;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;
import pl.sages.order.domain.order.OrderService;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;

@QuarkusTest
class PriceSynchronizationTest {
    @Inject OrderService orders;
    @Inject CircuitBreakerMaintenance breakers;

    @ConfigProperty(name = "product-stub.url")
    String stub;

    @Test
    void synchronizationUpdatesAvailablePricePreservesFallbackAndSkipsPlacedOrder() {
        breakers.reset("product-lookup");
        given().baseUri(stub).post("/__admin/reset").then().statusCode(200);
        var open = orders.createOrder(1234L);
        orders.addItem(open, 1001L, new Quantity(2), new Price(300, "PLN"));
        orders.addItem(open, 1997L, new Quantity(1), new Price(600, "PLN"));
        var placed = orders.createOrder(1234L);
        orders.addItem(placed, 1001L, new Quantity(1), new Price(500, "PLN"));
        orders.placeOrder(placed);
        given().put("/orders/sync/prices").then().statusCode(200);
        var current = orders.fetchFullOrder(open).orElseThrow();
        assertEquals(800, current.order().getSubtotalPrice());
        assertEquals(
                100,
                current.items().stream()
                        .filter(item -> item.getProductId() == 1001L)
                        .findFirst()
                        .orElseThrow()
                        .getPrice()
                        .value());
        assertEquals(
                600,
                current.items().stream()
                        .filter(item -> item.getProductId() == 1997L)
                        .findFirst()
                        .orElseThrow()
                        .getPrice()
                        .value());
        assertEquals(500, orders.fetchFullOrder(placed).orElseThrow().order().getTotalPrice());
    }
}
