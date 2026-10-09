package pl.sages.order;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

@QuarkusTest
class OpenApiContractTest {
    @Inject ObjectMapper json;

    @Test
    void validatesRealResponsesAndRejectsControlledContractChange() throws Exception {
        var contract =
                json.readTree(
                        given().accept("application/json")
                                .get("/openapi")
                                .then()
                                .statusCode(200)
                                .extract()
                                .asString());
        Path directory = Path.of("target", "openapi-contract");
        Files.createDirectories(directory);
        Files.writeString(
                directory.resolve("order-before.json"),
                json.writerWithDefaultPrettyPrinter().writeValueAsString(contract));
        long order =
                given().contentType("application/json")
                        .body(Map.of("customerId", 100))
                        .post("/orders")
                        .then()
                        .statusCode(200)
                        .extract()
                        .as(Long.class);
        var success =
                given().get("/orders/{id}", order).then().statusCode(200).extract().response();
        validate(contract, "/orders/{orderId}", "get", 200, success);
        var missing =
                given().get("/orders/{id}", Long.MAX_VALUE)
                        .then()
                        .statusCode(404)
                        .extract()
                        .response();
        validate(contract, "/orders/{orderId}", "get", 404, missing);
        var invalid =
                given().contentType("application/json")
                        .body(Map.of("discountPercentage", 101))
                        .post("/orders/{id}/apply-discount", order)
                        .then()
                        .statusCode(400)
                        .extract()
                        .response();
        validate(contract, "/orders/{orderId}/apply-discount", "post", 400, invalid);
        var broken = contract.deepCopy();
        ObjectNode customer =
                (ObjectNode)
                        broken.path("components")
                                .path("schemas")
                                .path("OrderView")
                                .path("properties")
                                .path("customerId");
        assertFalse(customer.isMissingNode());
        customer.put("type", "string");
        customer.remove("format");
        Files.writeString(
                directory.resolve("order-breaking.json"),
                json.writerWithDefaultPrettyPrinter().writeValueAsString(broken));
        assertThrows(
                AssertionError.class,
                () -> validate(broken, "/orders/{orderId}", "get", 200, success),
                "Changing customerId from number to string must reject the existing response");
    }

    private void validate(
            JsonNode contract, String path, String method, int status, Response response)
            throws Exception {
        var responseSchema =
                contract.path("paths")
                        .path(path)
                        .path(method)
                        .path("responses")
                        .path(Integer.toString(status))
                        .path("content")
                        .path("application/json")
                        .path("schema");
        assertFalse(
                responseSchema.isMissingNode(), "Missing documented response schema for " + status);
        ObjectNode root = json.createObjectNode();
        root.setAll((ObjectNode) responseSchema);
        root.set("components", contract.path("components"));
        var schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(root);
        var errors = schema.validate(json.readTree(response.asString()));
        assertTrue(errors.isEmpty(), errors.toString());
    }
}
