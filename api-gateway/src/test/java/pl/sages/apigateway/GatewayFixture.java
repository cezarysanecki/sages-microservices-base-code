package pl.sages.apigateway;

import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

public class GatewayFixture implements QuarkusTestResourceLifecycleManager {
    static final AtomicInteger activeStreams = new AtomicInteger();
    static final AtomicInteger effects = new AtomicInteger();
    static final AtomicInteger productCalls = new AtomicInteger();
    static final AtomicInteger productActive = new AtomicInteger();
    static final AtomicInteger productPeak = new AtomicInteger();
    static int fixturePort;
    static GenericContainer<?> redis;
    static final java.util.concurrent.ConcurrentHashMap<Long, String> prices =
            new java.util.concurrent.ConcurrentHashMap<>();
    private GenericContainer<?> consul;
    private HttpServer fixture;

    public Map<String, String> start() {
        try {
            consul =
                    new GenericContainer<>(DockerImageName.parse("hashicorp/consul:2.0.4"))
                            .withCommand("agent", "-dev", "-client=0.0.0.0")
                            .withExposedPorts(8500);
            consul.start();
            redis =
                    new GenericContainer<>(DockerImageName.parse("redis:8.10.2"))
                            .withExposedPorts(6379);
            redis.start();
            fixture = HttpServer.create(new InetSocketAddress("0.0.0.0", 0), 0);
            fixture.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            fixture.createContext(
                    "/",
                    exchange -> {
                        String path = exchange.getRequestURI().getPath();
                        if (path.startsWith("/orders/customer/")) {
                            long customer =
                                    Long.parseLong(path.substring(path.lastIndexOf('/') + 1));
                            int count =
                                    customer == 8002
                                            ? 12
                                            : customer == 8005
                                                    ? 0
                                                    : customer == 810001
                                                            ? 1
                                                            : customer == 810010
                                                                    ? 10
                                                                    : customer == 810100 ? 100 : 2;
                            java.util.List<java.util.Map<String, Object>> items =
                                    new java.util.ArrayList<>();
                            for (int i = 0; i < count; i++) {
                                items.add(
                                        Map.of(
                                                "productId",
                                                customer == 8001
                                                        ? 1001L
                                                        : customer == 8003
                                                                ? 1997L
                                                                : customer == 8004
                                                                        ? 1999L
                                                                        : customer >= 810001
                                                                                ? 10000L + i
                                                                                : 500L + i,
                                                "quantity",
                                                Map.of("value", 2),
                                                "price",
                                                Map.of(
                                                        "value",
                                                        "9007199254740993",
                                                        "currency",
                                                        "PLN")));
                            }
                            var orders =
                                    count == 0
                                            ? java.util.List.of()
                                            : java.util.List.of(
                                                    Map.of(
                                                            "order",
                                                            Map.of(
                                                                    "id",
                                                                    7,
                                                                    "customerId",
                                                                    customer,
                                                                    "orderDate",
                                                                    "2026-10-08",
                                                                    "discount",
                                                                    "10.00",
                                                                    "subtotalPrice",
                                                                    "600",
                                                                    "totalPrice",
                                                                    "540",
                                                                    "placed",
                                                                    false),
                                                            "items",
                                                            items));
                            byte[] data =
                                    new com.fasterxml.jackson.databind.ObjectMapper()
                                            .writeValueAsBytes(orders);
                            exchange.getResponseHeaders().set("Content-Type", "application/json");
                            exchange.sendResponseHeaders(200, data.length);
                            exchange.getResponseBody().write(data);
                            exchange.close();
                            return;
                        }
                        if (path.startsWith("/v1/products/")) {
                            long id = Long.parseLong(path.substring(path.lastIndexOf('/') + 1));
                            productCalls.incrementAndGet();
                            int active = productActive.incrementAndGet();
                            productPeak.accumulateAndGet(active, Math::max);
                            try {
                                Thread.sleep(
                                        id == 1999
                                                ? 2000
                                                : id >= 500 && id < 512 || id == 1001 || id == 1997
                                                        ? 100
                                                        : 0);
                                byte[] data =
                                        ("{\"id\":"
                                                        + id
                                                        + ",\"name\":\"Product "
                                                        + id
                                                        + "\",\"price\":\""
                                                        + prices.getOrDefault(
                                                                id, "9007199254740993")
                                                        + "\",\"currency\":\"PLN\"}")
                                                .getBytes(StandardCharsets.UTF_8);
                                exchange.getResponseHeaders()
                                        .set("Content-Type", "application/json");
                                exchange.sendResponseHeaders(id == 1997 ? 503 : 200, data.length);
                                exchange.getResponseBody().write(data);
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                            } finally {
                                productActive.decrementAndGet();
                                exchange.close();
                            }
                            return;
                        }
                        if (path.equals("/health")) {
                            exchange.sendResponseHeaders(200, 2);
                            exchange.getResponseBody().write("OK".getBytes());
                            exchange.close();
                            return;
                        }
                        if (path.equals("/slow")) {
                            activeStreams.incrementAndGet();
                            try {
                                exchange.sendResponseHeaders(200, 0);
                                for (int i = 0; i < 100; i++) {
                                    exchange.getResponseBody().write('x');
                                    exchange.getResponseBody().flush();
                                    Thread.sleep(100);
                                }
                            } catch (IOException ignored) {
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                            } finally {
                                activeStreams.decrementAndGet();
                                exchange.close();
                            }
                            return;
                        }
                        if (path.equals("/disconnect")) {
                            effects.incrementAndGet();
                            exchange.close();
                            return;
                        }
                        var h = exchange.getResponseHeaders();
                        h.set("Content-Type", "text/plain");
                        h.set("ETag", "\"stable\"");
                        h.set("Cache-Control", "private, max-age=60");
                        h.add("Set-Cookie", "a=1; Path=/");
                        h.add("Set-Cookie", "b=2; Path=/");
                        h.add("X-Multi", "one");
                        h.add("X-Multi", "two");
                        h.set("Connection", "X-Internal, keep-alive");
                        h.set("X-Internal", "secret");
                        if (path.equals("/redirect")) {
                            h.set(
                                    "Location",
                                    "http://"
                                            + exchange.getLocalAddress().getHostString()
                                            + ":"
                                            + fixturePort
                                            + "/next?q=x%20y");
                        }
                        byte[] incoming = exchange.getRequestBody().readAllBytes();
                        String output =
                                exchange.getRequestMethod()
                                        + "|"
                                        + exchange.getRequestURI().toASCIIString()
                                        + "|"
                                        + new String(incoming, StandardCharsets.UTF_8)
                                        + "|secret="
                                        + exchange.getRequestHeaders().getFirst("X-Remove")
                                        + "|id="
                                        + exchange.getRequestHeaders().getFirst("X-Request-ID");
                        byte[] data =
                                path.equals("/large")
                                        ? new byte[8192]
                                        : output.getBytes(StandardCharsets.UTF_8);
                        int status =
                                path.equals("/redirect")
                                        ? 302
                                        : path.equals("/missing")
                                                ? 404
                                                : path.equals("/not-modified") ? 304 : 200;
                        if (exchange.getRequestMethod().equals("HEAD") || status == 304) {
                            exchange.sendResponseHeaders(status, -1);
                        } else {
                            exchange.sendResponseHeaders(status, data.length);
                            exchange.getResponseBody().write(data);
                        }
                        exchange.close();
                    });
            fixture.start();
            fixturePort = fixture.getAddress().getPort();
            String host;
            try (DatagramSocket socket = new DatagramSocket()) {
                socket.connect(InetAddress.getByName("1.1.1.1"), 53);
                host = socket.getLocalAddress().getHostAddress();
            }
            String base = "http://" + consul.getHost() + ":" + consul.getMappedPort(8500);
            String payload =
                    "{\"ID\":\"fixture\",\"Name\":\"order-service\",\"Address\":\""
                            + host
                            + "\",\"Port\":"
                            + fixturePort
                            + ",\"Check\":{\"HTTP\":\"http://"
                            + host
                            + ":"
                            + fixturePort
                            + "/health\",\"Interval\":\"1s\",\"Timeout\":\"1s\"}}";
            HttpClient client = HttpClient.newHttpClient();
            if (client.send(
                                    HttpRequest.newBuilder(
                                                    URI.create(base + "/v1/agent/service/register"))
                                            .PUT(HttpRequest.BodyPublishers.ofString(payload))
                                            .build(),
                                    HttpResponse.BodyHandlers.discarding())
                            .statusCode()
                    != 200) {
                throw new IllegalStateException("Registration failed");
            }
            client.send(
                    HttpRequest.newBuilder(URI.create(base + "/v1/agent/service/register"))
                            .PUT(
                                    HttpRequest.BodyPublishers.ofString(
                                            payload.replace("fixture", "product-fixture")
                                                    .replace("order-service", "product-service")))
                            .build(),
                    HttpResponse.BodyHandlers.discarding());
            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (client.send(
                                    HttpRequest.newBuilder(
                                                    URI.create(
                                                            base
                                                                    + "/v1/health/service/order-service?passing=true"))
                                            .build(),
                                    HttpResponse.BodyHandlers.ofString())
                            .body()
                            .equals("[]")
                    || client.send(
                                    HttpRequest.newBuilder(
                                                    URI.create(
                                                            base
                                                                    + "/v1/health/service/product-service?passing=true"))
                                            .build(),
                                    HttpResponse.BodyHandlers.ofString())
                            .body()
                            .equals("[]")) {
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("Consul never marked fixture healthy");
                }
                Thread.sleep(100);
            }
            return Map.of(
                    "quarkus.redis.hosts",
                    "redis://" + redis.getHost() + ":" + redis.getMappedPort(6379),
                    "product.cache.ttl-seconds",
                    "1",
                    "quarkus.rest-client.consul-service-discovery.url",
                    base,
                    "gateway.max-bytes",
                    "4096",
                    "gateway.deadline-ms",
                    "800");
        } catch (Exception failure) {
            stop();
            throw new IllegalStateException(failure);
        }
    }

    public void stop() {
        if (fixture != null) {
            fixture.stop(0);
        }
        if (consul != null) {
            consul.stop();
        }
        if (redis != null) {
            redis.stop();
        }
    }
}
