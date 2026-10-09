package pl.sages.apigateway;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@QuarkusTest
@QuarkusTestResource(GatewayFixture.class)
class GatewayTest {
    @TestHTTPResource URI base;

    @Test
    void unknownAndUnavailableAreControlled() {
        RestAssured.get("/gateway/unknown/orders").then().statusCode(404);
        RestAssured.get("/gateway/payments-service/payments").then().statusCode(503);
    }

    @Test
    void preservesRawQueryBodyStatusAndFiltersDynamicConnectionHeaders() {
        var response =
                RestAssured.given()
                        .urlEncodingEnabled(false)
                        .header("X-Request-ID", "request-19")
                        .header("Connection", "X-Remove")
                        .header("X-Remove", "do-not-forward")
                        .contentType("application/json")
                        .body("{\"customerId\":7}")
                        .post("/gateway/order-service/echo%20path?a=x%20y&a=%2B");
        response.then()
                .statusCode(200)
                .header("X-Request-ID", "request-19")
                .header("ETag", "\"stable\"")
                .header("Cache-Control", "private, max-age=60")
                .body(
                        Matchers.equalTo(
                                "POST|/echo%20path?a=x%20y&a=%2B|{\"customerId\":7}|secret=null|id=request-19"));
        Assertions.assertNull(response.header("X-Internal"));
        Assertions.assertEquals(2, response.headers().getValues("Set-Cookie").size());
        Assertions.assertEquals(2, response.headers().getValues("X-Multi").size());
        RestAssured.get("/gateway/order-service/missing").then().statusCode(404);
    }

    @Test
    void redirectsRemainAtGatewayAndHeadAnd304HaveNoBody() {
        RestAssured.given()
                .redirects()
                .follow(false)
                .get("/gateway/order-service/redirect")
                .then()
                .statusCode(302)
                .header("Location", "/gateway/order-service/next?q=x%20y");
        RestAssured.head("/gateway/order-service/echo")
                .then()
                .statusCode(200)
                .body(Matchers.equalTo(""));
        RestAssured.get("/gateway/order-service/not-modified")
                .then()
                .statusCode(304)
                .body(Matchers.equalTo(""));
    }

    @Test
    void requestAndResponseBufferLimitsAreEnforced() {
        RestAssured.given()
                .body("x".repeat(4097))
                .post("/gateway/order-service/echo")
                .then()
                .statusCode(413);
        RestAssured.get("/gateway/order-service/large").then().statusCode(502);
    }

    @Test
    void deadlineCoversBodyAndCancelsUpstream() throws Exception {
        long start = System.nanoTime();
        RestAssured.get("/gateway/order-service/slow").then().statusCode(504);
        Assertions.assertTrue(System.nanoTime() - start < Duration.ofSeconds(3).toNanos());
        awaitNoStreams();
    }

    @Test
    void disconnectedClientLeavesOnlyBoundedWork() throws Exception {
        try (Socket socket = new Socket(base.getHost(), base.getPort())) {
            socket.getOutputStream()
                    .write(
                            ("GET /gateway/order-service/slow HTTP/1.1\r\n"
                                            + "Host: localhost\r\n"
                                            + "Connection: close\r\n\r\n")
                                    .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            Thread.sleep(150);
        }
        awaitNoStreams();
    }

    @Test
    void modifyingRequestIsNeverRetriedAfterAmbiguousDisconnect() {
        int before = GatewayFixture.effects.get();
        RestAssured.given()
                .body("charge")
                .post("/gateway/order-service/disconnect")
                .then()
                .statusCode(503);
        Assertions.assertEquals(before + 1, GatewayFixture.effects.get());
    }

    private void awaitNoStreams() throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (GatewayFixture.activeStreams.get() != 0 && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        Assertions.assertEquals(0, GatewayFixture.activeStreams.get());
    }
}
