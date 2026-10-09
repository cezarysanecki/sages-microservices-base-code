package pl.sages.product;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

@QuarkusTest
class ProductHttpCacheTest {
    private long firstId() {
        Number id = given().get("/products").then().statusCode(200).extract().path("items[0].id");
        return id.longValue();
    }

    private Response read(long id) {
        return given().get("/products/{id}", id).then().statusCode(200).extract().response();
    }

    @Test
    void stableTagAndConditionalResponsesHaveCorrectMetadataAndNoBody() {
        long id = firstId();
        Response first = read(id);
        String tag = first.header("ETag");
        assertNotNull(tag);
        assertEquals(tag, read(id).header("ETag"));
        assertTrue(first.header("Cache-Control").contains("private"));
        assertTrue(first.header("Cache-Control").contains("max-age=3600"));
        assertNotNull(
                ZonedDateTime.parse(
                        first.header("Last-Modified"), DateTimeFormatter.RFC_1123_DATE_TIME));
        for (String validator : new String[] {tag, "W/" + tag, "*", "\"other\", " + tag}) {
            Response cached =
                    given().header("If-None-Match", validator)
                            .get("/products/{id}", id)
                            .then()
                            .extract()
                            .response();
            assertEquals(304, cached.statusCode(), "If-None-Match: " + validator);
            assertEquals("", cached.body().asString());
            assertEquals(tag, cached.header("ETag"));
            assertEquals(first.header("Cache-Control"), cached.header("Cache-Control"));
        }
        given().header("If-None-Match", tag)
                .get("/products/{id}", Long.MAX_VALUE)
                .then()
                .statusCode(404);
    }

    @Test
    void changedRepresentationInvalidatesPreviousTagAndKeepsExactPrice() {
        long id = firstId();
        Response first = read(id);
        Map<String, Object> original = first.jsonPath().getMap("$");
        var changed = new LinkedHashMap<>(original);
        changed.put("name", "Changed HTTP cache product");
        changed.put("price", "9007199254740993");
        try {
            given().contentType("application/json")
                    .body(changed)
                    .put("/products/{id}", id)
                    .then()
                    .statusCode(204);
            Response current =
                    given().header("If-None-Match", first.header("ETag"))
                            .get("/products/{id}", id)
                            .then()
                            .statusCode(200)
                            .extract()
                            .response();
            assertNotEquals(first.header("ETag"), current.header("ETag"));
            assertEquals("9007199254740993", current.path("price"));
            assertEquals(changed.get("name"), current.path("name"));
            given().header("If-None-Match", current.header("ETag"))
                    .get("/products/{id}", id)
                    .then()
                    .statusCode(304);
        } finally {
            given().contentType("application/json")
                    .body(original)
                    .put("/products/{id}", id)
                    .then()
                    .statusCode(204);
        }
        assertEquals(first.header("ETag"), read(id).header("ETag"));
    }

    @Test
    void invalidChangeLeavesRepresentationAndTagUnchanged() {
        long id = firstId();
        Response first = read(id);
        Map<String, Object> invalid = first.jsonPath().getMap("$");
        invalid.put("price", "1.5");
        invalid.put("name", "Should not persist");
        given().contentType("application/json")
                .body(invalid)
                .put("/products/{id}", id)
                .then()
                .statusCode(400);
        assertEquals(first.header("ETag"), read(id).header("ETag"));
    }
}
