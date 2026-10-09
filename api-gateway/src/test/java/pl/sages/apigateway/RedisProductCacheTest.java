package pl.sages.apigateway;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import jakarta.inject.Inject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.DockerClientFactory;
import pl.sages.apigateway.composition.ProductCache;

@QuarkusTest
class RedisProductCacheTest {
    @Inject ProductCache cache;
    private static final Map<Integer, Map<String, Integer>> calls = new ConcurrentHashMap<>();

    @BeforeEach
    void reset() throws Exception {
        long until = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (GatewayFixture.productActive.get() > 0 && System.nanoTime() < until) {
            Thread.sleep(10);
        }
        assertEquals(0, GatewayFixture.productActive.get());
        assertEquals(
                0, GatewayFixture.redis.execInContainer("redis-cli", "FLUSHALL").getExitCode());
        cache.enabled(false);
        GatewayFixture.prices.clear();
        GatewayFixture.productCalls.set(0);
    }

    @AfterEach
    void disable() {
        cache.enabled(false);
        GatewayFixture.prices.clear();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 10, 100})
    void remoteCallsChangeFromNToZeroForWarmCache(int count) {
        String route = "/order-details/" + (count == 1 ? 810001 : count == 10 ? 810010 : 810100);
        RestAssured.get(route).then().statusCode(200).body("partial", equalTo(false));
        int uncached = GatewayFixture.productCalls.get();
        assertEquals(count, uncached);
        cache.enabled(true);
        RestAssured.get(route).then().statusCode(200).body("partial", equalTo(false));
        int cold = GatewayFixture.productCalls.get() - uncached;
        assertEquals(count, cold);
        RestAssured.get(route)
                .then()
                .statusCode(200)
                .body("partial", equalTo(false))
                .body("orders[0].products[0].price", equalTo("9007199254740993"));
        int warm = GatewayFixture.productCalls.get() - uncached - cold;
        assertEquals(0, warm);
        calls.put(count, Map.of("uncached", uncached, "cold", cold, "warm", warm));
    }

    @Test
    void ttlBoundsStalenessAndInvalidationMakesChangedPriceVisible() throws Exception {
        cache.enabled(true);
        RestAssured.get("/order-details/8001")
                .then()
                .statusCode(200)
                .body("orders[0].products[0].price", equalTo("9007199254740993"));
        GatewayFixture.prices.put(1001L, "777");
        RestAssured.get("/order-details/8001")
                .then()
                .statusCode(200)
                .body("orders[0].products[0].price", equalTo("9007199254740993"));
        long began = System.nanoTime();
        long until = began + Duration.ofSeconds(3).toNanos();
        String price = null;
        while (System.nanoTime() < until) {
            price =
                    RestAssured.get("/order-details/8001")
                            .then()
                            .statusCode(200)
                            .extract()
                            .jsonPath()
                            .getString("orders[0].products[0].price");
            if ("777".equals(price)) {
                break;
            }
            Thread.sleep(20);
        }
        assertEquals("777", price);
        assertTrue(System.nanoTime() - began < Duration.ofSeconds(3).toNanos());
        GatewayFixture.prices.put(1001L, "888");
        RestAssured.delete("/cache/products/1001").then().statusCode(204);
        RestAssured.get("/order-details/8001")
                .then()
                .statusCode(200)
                .body("orders[0].products[0].price", equalTo("888"));
    }

    @Test
    void failedProductResultsAreNeverCached() {
        cache.enabled(true);
        for (int i = 0; i < 2; i++) {
            RestAssured.get("/order-details/8003")
                    .then()
                    .statusCode(200)
                    .body("partial", equalTo(true))
                    .body("orders[0].products[0].status", equalTo("UNAVAILABLE"));
        }
        assertEquals(2, GatewayFixture.productCalls.get());
    }

    @Test
    void pausedRedisIsBypassedAndAdministrativeInvalidationFailsExplicitly() {
        cache.enabled(true);
        var docker = DockerClientFactory.instance().client();
        docker.pauseContainerCmd(GatewayFixture.redis.getContainerId()).exec();
        try {
            long began = System.nanoTime();
            RestAssured.get("/order-details/810010")
                    .then()
                    .statusCode(200)
                    .body("partial", equalTo(false));
            assertTrue(System.nanoTime() - began < Duration.ofSeconds(3).toNanos());
            assertEquals(10, GatewayFixture.productCalls.get());
            RestAssured.delete("/cache/products/10000").then().statusCode(503);
        } finally {
            docker.unpauseContainerCmd(GatewayFixture.redis.getContainerId()).exec();
        }
    }

    @AfterAll
    static void saveEvidence() throws Exception {
        Files.createDirectories(Path.of("target", "cache"));
        Files.writeString(
                Path.of("target", "cache", "calls.json"),
                new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(calls));
    }
}
