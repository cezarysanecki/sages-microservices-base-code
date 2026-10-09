package pl.sages.order;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import io.smallrye.faulttolerance.api.CircuitBreakerState;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import pl.sages.order.infrastructure.http.product.ProductLookup;

@QuarkusTest
@QuarkusTestResource(ProductStubTestResource.class)
class ProductResilienceTest {
    @Inject ProductLookup products;
    @Inject CircuitBreakerMaintenance breakers;

    @ConfigProperty(name = "product-stub.url")
    String stub;

    @BeforeEach
    void reset() {
        breakers.reset("product-lookup");
        given().baseUri(stub).post("/__admin/reset").then().statusCode(200);
    }

    private int count() {
        return given().baseUri(stub)
                .get("/__admin/requests")
                .then()
                .statusCode(200)
                .extract()
                .path("requests.size()");
    }

    @Test
    void healthyLookupHasOneRequestAndMissingProductHasNoRetry() {
        var product = products.byId(1001).orElseThrow();
        assertEquals(100, product.price());
        assertEquals(1, count());
        assertTrue(products.byId(999999).isEmpty());
        assertEquals(2, count());
        assertEquals(CircuitBreakerState.CLOSED, breakers.currentState("product-lookup"));
    }

    @ParameterizedTest
    @ValueSource(longs = {1997, 1998, 1999})
    void transientFailuresHaveThreeAttemptsAndBoundedFallback(long id) {
        long started = System.nanoTime();
        long fallbacks = products.fallbackCount();
        assertTrue(products.byId(id).isEmpty());
        assertEquals(3, count());
        assertEquals(fallbacks + 1, products.fallbackCount());
        assertTrue(
                System.nanoTime() - started < Duration.ofSeconds(4).toNanos(),
                "Shared operation budget exceeded");
    }

    @Test
    void openCircuitSendsNoRequestAndAllowsOnlyOneSuccessfulProbeAfterDelay() throws Exception {
        var changes = new CopyOnWriteArrayList<CircuitBreakerState>();
        breakers.onStateChange("product-lookup", changes::add);
        products.byId(1997);
        products.byId(1997);
        assertEquals(6, count());
        assertEquals(CircuitBreakerState.OPEN, breakers.currentState("product-lookup"));
        assertTrue(products.byId(1001).isEmpty());
        assertEquals(6, count());
        given().baseUri(stub).post("/__admin/delay?ms=300").then().statusCode(200);
        Thread.sleep(1100); // fixed breaker delay, not random supplier latency
        try (var executor = Executors.newSingleThreadExecutor()) {
            var probe = executor.submit(() -> products.byId(1001));
            long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
            while (count() < 7 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertEquals(CircuitBreakerState.HALF_OPEN, breakers.currentState("product-lookup"));
            assertTrue(products.byId(1001).isEmpty());
            assertEquals(7, count());
            assertTrue(probe.get(3, TimeUnit.SECONDS).isPresent());
        }
        assertEquals(CircuitBreakerState.CLOSED, breakers.currentState("product-lookup"));
        assertEquals(
                List.of(
                        CircuitBreakerState.OPEN,
                        CircuitBreakerState.HALF_OPEN,
                        CircuitBreakerState.CLOSED),
                changes);
        assertTrue(products.byId(1001).isPresent());
        assertEquals(8, count());
    }
}
