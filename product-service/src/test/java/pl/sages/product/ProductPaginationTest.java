package pl.sages.product;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@QuarkusTest
class ProductPaginationTest {
    @Inject EntityManager em;

    @ParameterizedTest
    @CsvSource({"0,10,true,false", "1,10,false,false", "2,5,false,true", "3,0,false,true"})
    void firstMiddleLastAndEmptyPage(int page, int count, boolean first, boolean last) {
        given().queryParam("page", page)
                .queryParam("size", 10)
                .get("/products")
                .then()
                .statusCode(200)
                .body("items.size()", equalTo(count))
                .body("page", equalTo(page))
                .body("size", equalTo(10))
                .body("totalElements", equalTo(25))
                .body("totalPages", equalTo(3))
                .body("first", equalTo(first))
                .body("last", equalTo(last));
    }

    @Test
    void projectionSelectsOnlyRequestedFieldsAndNavigationPreservesThem() {
        var response =
                given().queryParam("fields", "name,price")
                        .queryParam("size", 10)
                        .get("/products")
                        .then()
                        .statusCode(200)
                        .extract()
                        .response();
        Map<String, Object> item = response.path("items[0]");
        assertEquals(Set.of("name", "price"), item.keySet());
        assertInstanceOf(String.class, item.get("price"));
        assertNull(response.path("previous"));
        String next = response.path("next");
        assertNotNull(next);
        var second =
                given().get(next)
                        .then()
                        .statusCode(200)
                        .body("page", equalTo(1))
                        .extract()
                        .response();
        Map<String, Object> nextItem = second.path("items[0]");
        assertEquals(item.keySet(), nextItem.keySet());
        String previous = second.path("previous");
        given().get(previous).then().statusCode(200).body("page", equalTo(0));
    }

    @Test
    void stableOrderAndOneProductReadMatchFullProjection() {
        var response = given().get("/products").then().statusCode(200).extract().response();
        Map<String, Object> item = response.path("items[0]");
        assertEquals(6, item.size());
        Number id = (Number) item.get("id");
        given().get("/products/{id}", id.longValue())
                .then()
                .statusCode(200)
                .body("name", equalTo(item.get("name")))
                .body("price", equalTo(item.get("price")));
        given().get("/products/{id}", Long.MAX_VALUE).then().statusCode(404);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "unknown",
                "name,",
                "class",
                "name;delete",
                "category.categoryName",
                "id,drop table product"
            })
    void rejectsUnknownOrUnsafeProjection(String field) {
        given().queryParam("fields", field).get("/products").then().statusCode(400);
    }

    @ParameterizedTest
    @CsvSource({"-1,10", "0,0", "0,-1", "0,101", "2147483647,100"})
    void validatesPaginationBounds(int page, int size) {
        given().queryParam("page", page)
                .queryParam("size", size)
                .get("/products")
                .then()
                .statusCode(400);
    }

    @Test
    void physicalColumnsUseSnakeCase() {
        var columns =
                em.createNativeQuery(
                                "select column_name from information_schema.columns where"
                                        + " table_schema='public' and table_name='product'")
                        .getResultList();
        assertTrue(
                columns.containsAll(
                        Set.of(
                                "id",
                                "name",
                                "description",
                                "price",
                                "currency",
                                "category_name",
                                "category_group")));
    }
}
