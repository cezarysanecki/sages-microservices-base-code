package pl.sages.order;

import static org.junit.jupiter.api.Assertions.*;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.V4Pact;
import au.com.dius.pact.core.model.annotations.Pact;
import au.com.dius.pact.core.model.annotations.PactDirectory;
import io.quarkus.rest.client.reactive.QuarkusRestClientBuilder;
import io.quarkus.test.junit.QuarkusTest;
import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import pl.sages.order.infrastructure.http.product.ProductApi;
import pl.sages.order.infrastructure.http.product.ProductLookup;

@QuarkusTest
@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(providerName = "products", hostInterface = "localhost")
@PactDirectory("target/pacts")
class ProductPactConsumerTest {
    @Pact(provider = "products", consumer = "orders")
    public V4Pact exists(PactDslWithProvider builder) {
        return builder.given("product 1 exists")
                .uponReceiving("read an exact USD price")
                .path("/v1/products/1")
                .method("GET")
                .willRespondWith()
                .status(200)
                .headers(Map.of("Content-Type", "application/json"))
                .body(
                        "{\"id\":1,\"name\":\"Test"
                                + " product\",\"price\":\"9007199254740993\",\"currency\":\"USD\"}")
                .toPact(V4Pact.class);
    }

    @Pact(provider = "products", consumer = "orders")
    public V4Pact missing(PactDslWithProvider builder) {
        return builder.given("product 1000000 does not exist")
                .uponReceiving("read a missing product")
                .path("/v1/products/1000000")
                .method("GET")
                .willRespondWith()
                .status(404)
                .toPact(V4Pact.class);
    }

    @Test
    @PactTestFor(pactMethod = "exists")
    void exactPrice(MockServer mock) {
        var product = lookup(mock).byId(1).orElseThrow();
        assertEquals(9007199254740993L, product.price());
        assertEquals("USD", product.currency());
    }

    @Test
    @PactTestFor(pactMethod = "missing")
    void missingIsOptionalEmpty(MockServer mock) {
        assertTrue(lookup(mock).byId(1000000).isEmpty());
    }

    private ProductLookup lookup(MockServer mock) {
        var api =
                QuarkusRestClientBuilder.newBuilder()
                        .baseUri(URI.create(mock.getUrl()))
                        .build(ProductApi.class);
        return new ProductLookup(api);
    }
}
