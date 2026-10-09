package pl.sages.product;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

@QuarkusTest
class ApiVersioningTest {
    @Inject MutableClock clock;

    @Test
    void sameUseCaseSupportsOldConsumerDuringMigrationAndV2AfterSunset() {
        Number productId =
                given().get("/products").then().statusCode(200).extract().path("items[0].id");
        long id = productId.longValue();
        try {
            for (Instant time :
                    new Instant[] {
                        Instant.parse("2026-08-31T23:59:59Z"),
                        Instant.parse("2026-10-08T00:00:00Z"),
                        Instant.parse("2027-06-30T23:59:59Z")
                    }) {
                clock.set(time);
                var v1 = given().get("/v1/products/{id}", id).then().extract().response();
                var v2 =
                        given().get("/v2/products/{id}", id)
                                .then()
                                .statusCode(200)
                                .extract()
                                .response();
                assertNull(v2.header("Deprecation"));
                assertNull(v2.header("Sunset"));
                assertNull(v2.header("Link"));
                assertTrue(v2.jsonPath().getMap("$").containsKey("money"));
                assertNull(v2.path("price"));
                if (time.isBefore(Instant.parse("2027-06-30T23:59:59Z"))) {
                    assertEquals(200, v1.statusCode());
                    Map<String, Object> body = v1.jsonPath().getMap("$");
                    validateV1Consumer(body);
                    assertEquals(v1.<String>path("price"), v2.<String>path("money.amount"));
                    assertEquals(v1.<String>path("currency"), v2.<String>path("money.currency"));
                    var breaking = new LinkedHashMap<>(body);
                    breaking.remove("price");
                    assertThrows(AssertionError.class, () -> validateV1Consumer(breaking));
                } else {
                    assertEquals(410, v1.statusCode());
                    assertEquals(410, (Integer) v1.path("status"));
                    assertEquals("/v2/products", v1.path("successor"));
                    assertTrue(v1.contentType().startsWith("application/problem+json"));
                }
                if (time.isBefore(Instant.parse("2026-09-01T00:00:00Z"))) {
                    assertNull(v1.header("Deprecation"));
                } else {
                    assertEquals(
                            "@" + Instant.parse("2026-09-01T00:00:00Z").getEpochSecond(),
                            v1.header("Deprecation"));
                    assertEquals(
                            Instant.parse("2027-06-30T23:59:59Z"),
                            DateTimeFormatter.RFC_1123_DATE_TIME.parse(
                                    v1.header("Sunset"), Instant::from));
                    assertTrue(
                            v1.headers()
                                    .getValues("Link")
                                    .toString()
                                    .contains("successor-version"));
                    assertTrue(v1.headers().getValues("Link").toString().contains("deprecation"));
                }
            }
        } finally {
            clock.set(Instant.parse("2026-10-08T00:00:00Z"));
        }
    }

    @Test
    void missingProductRemains404InBothVersionsBeforeSunset() {
        given().get("/v1/products/{id}", Long.MAX_VALUE).then().statusCode(404);
        given().get("/v2/products/{id}", Long.MAX_VALUE).then().statusCode(404);
    }

    private static void validateV1Consumer(Map<String, Object> body) {
        assertEquals(
                Set.of("id", "name", "description", "price", "currency", "category"),
                body.keySet());
        assertInstanceOf(Number.class, body.get("id"));
        assertInstanceOf(String.class, body.get("price"));
        Long.parseLong((String) body.get("price"));
    }
}
