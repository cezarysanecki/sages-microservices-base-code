package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hazelcast.client.HazelcastClient;
import com.hazelcast.client.config.ClientConfig;
import com.hazelcast.map.IMap;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.MountableFile;

class HazelcastIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final List<Process> processes = new ArrayList<>();

    @Test
    void twoOrderClientsShareExactMoneyMeasureStampedeAndLoseMajorityWithBounded503()
            throws Exception {
        Files.createDirectories(Path.of("target", "hazelcast"));
        String cluster = "test-" + UUID.randomUUID();
        Path config = Path.of("target", "hazelcast", "members.yaml").toAbsolutePath();
        Files.writeString(
                config,
                Files.readString(Path.of("..", "hazelcast.yaml"))
                        .replace("microservices-training", cluster));
        try (var network = Network.newNetwork();
                var first = node("hz-1", network, config);
                var second = node("hz-2", network, config);
                var third = node("hz-3", network, config);
                var orderDb = db();
                var productDb = db();
                var kafka = new KafkaContainer("apache/kafka:4.3.1");
                var rabbit =
                        new GenericContainer<>("rabbitmq:4.3.6-management")
                                .withExposedPorts(5672)
                                .waitingFor(
                                        Wait.forLogMessage(".*Server startup complete.*\\n", 1))) {
            Startables.deepStart(first, second, third, orderDb, productDb, kafka, rabbit).join();
            String addresses =
                    String.join(",", List.of(address(first), address(second), address(third)));
            var clientConfig = new ClientConfig().setClusterName(cluster);
            clientConfig.getNetworkConfig().setSmartRouting(false).addAddress(addresses.split(","));
            clientConfig
                    .getConnectionStrategyConfig()
                    .getConnectionRetryConfig()
                    .setClusterConnectTimeoutMillis(5000);
            clientConfig.setProperty("hazelcast.client.invocation.timeout.seconds", "2");
            var observer = HazelcastClient.newHazelcastClient(clientConfig);
            try {
                await(() -> observer.getCluster().getMembers().size() == 3, Duration.ofSeconds(45));
                IMap<Long, String> cache = observer.getMap("product-prices");
                int product = port();
                int order1 = port();
                int order2 = port();
                launch(
                        "product-service",
                        "product",
                        product,
                        productDb,
                        true,
                        addresses,
                        cluster,
                        kafka,
                        rabbit,
                        List.of(
                                "-Dproducts.seed.count=100",
                                "-Dtraining.price.source-delay-ms=150"));
                ready(product);
                launch(
                        "order-service",
                        "order-1",
                        order1,
                        orderDb,
                        true,
                        addresses,
                        cluster,
                        kafka,
                        rabbit,
                        List.of("-Dquarkus.rest-client.product-price-api.url=" + base(product)));
                ready(order1);
                launch(
                        "order-service",
                        "order-2",
                        order2,
                        orderDb,
                        false,
                        addresses,
                        cluster,
                        kafka,
                        rabbit,
                        List.of("-Dquarkus.rest-client.product-price-api.url=" + base(product)));
                ready(order2);
                // Prime both client connections without populating the product under test.
                assertEquals(404, get(order1, "/orders/price-preview/999999").statusCode());
                assertEquals(404, get(order2, "/orders/price-preview/999999").statusCode());
                update(product, "9007199254740993", "USD", 204);
                cache.clear();
                long sourceBefore = sourceCalls(order1) + sourceCalls(order2);
                long dbBefore = databaseReads(product);
                List<Double> cold = parallel(List.of(order1, order2));
                long coldCalls = sourceCalls(order1) + sourceCalls(order2) - sourceBefore;
                long coldDb = databaseReads(product) - dbBefore;
                assertTrue(
                        coldCalls > 1 && coldCalls <= 20,
                        "Controlled delay exposes concurrent misses: " + coldCalls);
                assertTrue(coldDb > 0 && coldDb <= coldCalls);
                sourceBefore = sourceCalls(order1) + sourceCalls(order2);
                dbBefore = databaseReads(product);
                List<Double> warm = parallel(List.of(order1, order2));
                assertEquals(0, sourceCalls(order1) + sourceCalls(order2) - sourceBefore);
                assertEquals(0, databaseReads(product) - dbBefore);
                assertMoney(get(order1, "/orders/price-preview/1"), "9007199254740993", "USD");
                assertMoney(get(order2, "/orders/price-preview/1"), "9007199254740993", "USD");
                // The cached transport is JSON of JDK types, not Product or Order objects.
                assertTrue(cache.get(1L).contains("\"currency\":\"USD\""));
                var created = send(order1, "/orders", "POST", "{\"customerId\":42}");
                assertEquals(200, created.statusCode());
                long id = JSON.readTree(created.body()).asLong();
                var added =
                        send(
                                order1,
                                "/orders/" + id + "/catalog-items",
                                "POST",
                                "{\"productId\":1,\"quantity\":{\"value\":1}}");
                assertEquals(202, added.statusCode(), added.body());
                var order = JSON.readTree(get(order1, "/orders/" + id).body());
                assertEquals(
                        "USD", order.path("items").get(0).path("price").path("currency").asText());
                assertEquals(
                        "9007199254740993",
                        order.path("items").get(0).path("price").path("value").asText());
                // Price update invalidates only after successful DB commit.
                update(product, "9007199254740995", "USD", 204);
                assertMoney(get(order2, "/orders/price-preview/1"), "9007199254740995", "USD");
                update(product, "-1", "USD", 400);
                long callsBefore = sourceCalls(order1);
                assertMoney(get(order1, "/orders/price-preview/1"), "9007199254740995", "USD");
                assertEquals(callsBefore, sourceCalls(order1));
                // Direct DB change has no invalidation: demonstrate the configured 2 s upper bound.
                try (var connection =
                                DriverManager.getConnection(jdbc(productDb), "quarkus", "quarkus");
                        var sql = connection.createStatement()) {
                    sql.executeUpdate("UPDATE product SET price=9007199254740997 WHERE id=1");
                }
                assertMoney(get(order1, "/orders/price-preview/1"), "9007199254740995", "USD");
                Thread.sleep(2200);
                assertMoney(get(order1, "/orders/price-preview/1"), "9007199254740997", "USD");
                // Replicate many values, then stop one real member and prove every value remains.
                var values = new LinkedHashMap<Long, String>();
                for (long i = 1; i <= 100; i++) {
                    values.put(
                            i,
                            "{\"productId\":"
                                    + i
                                    + ",\"value\":\"9007199254740997\",\"currency\":\"USD\"}");
                }
                cache.putAll(values);
                first.stop();
                await(() -> observer.getCluster().getMembers().size() == 2, Duration.ofSeconds(30));
                assertEquals(values, cache.getAll(values.keySet()));
                assertMoney(get(order2, "/orders/price-preview/1"), "9007199254740997", "USD");
                second.stop();
                await(() -> observer.getCluster().getMembers().size() == 1, Duration.ofSeconds(30));
                long started = System.nanoTime();
                var unavailable = get(order1, "/orders/price-preview/1");
                double failureMs = elapsed(started);
                assertEquals(503, unavailable.statusCode(), unavailable.body());
                assertTrue(failureMs < 2500, "Cache failure must be bounded: " + failureMs);
                var evidence = new LinkedHashMap<String, Object>();
                evidence.put(
                        "cold",
                        Map.of(
                                "sourceCalls",
                                coldCalls,
                                "databaseReads",
                                coldDb,
                                "p50Ms",
                                percentile(cold, 0.5),
                                "p95Ms",
                                percentile(cold, 0.95)));
                evidence.put(
                        "warm",
                        Map.of(
                                "sourceCalls",
                                0,
                                "databaseReads",
                                0,
                                "p50Ms",
                                percentile(warm, 0.5),
                                "p95Ms",
                                percentile(warm, 0.95)));
                evidence.put(
                        "majorityLoss",
                        Map.of("status", unavailable.statusCode(), "elapsedMs", failureMs));
                Files.writeString(
                        Path.of("target", "hazelcast", "evidence.json"),
                        JSON.writerWithDefaultPrettyPrinter().writeValueAsString(evidence));
            } finally {
                observer.shutdown();
                for (var process : processes) {
                    process.destroy();
                    if (!process.waitFor(5, TimeUnit.SECONDS)) {
                        process.destroyForcibly();
                    }
                }
                for (var node : List.of(first, second, third)) {
                    if (node.isRunning()) {
                        Files.writeString(
                                Path.of(
                                        "target",
                                        "hazelcast",
                                        node.getNetworkAliases().getFirst() + ".log"),
                                node.getLogs());
                    }
                }
            }
        }
    }

    private List<Double> parallel(List<Integer> ports) throws Exception {
        try (var pool = Executors.newFixedThreadPool(20)) {
            var start = new CountDownLatch(1);
            var futures = new ArrayList<Future<Double>>();
            for (int i = 0; i < 20; i++) {
                int port = ports.get(i % ports.size());
                futures.add(
                        pool.submit(
                                () -> {
                                    start.await();
                                    long begun = System.nanoTime();
                                    assertMoney(
                                            get(port, "/orders/price-preview/1"),
                                            "9007199254740993",
                                            "USD");
                                    return elapsed(begun);
                                }));
            }
            start.countDown();
            var results = new ArrayList<Double>();
            for (var future : futures) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }
            return results;
        }
    }

    private static void assertMoney(HttpResponse<String> response, String value, String currency)
            throws Exception {
        assertEquals(200, response.statusCode(), response.body());
        var money = JSON.readTree(response.body());
        assertEquals(value, money.path("value").asText());
        assertTrue(money.path("value").isTextual());
        assertEquals(currency, money.path("currency").asText());
    }

    private static double elapsed(long start) {
        return (System.nanoTime() - start) / 1_000_000.0;
    }

    private static double percentile(List<Double> values, double p) {
        return values.stream().sorted().toList().get((int) Math.ceil(values.size() * p) - 1);
    }

    private static long sourceCalls(int port) throws Exception {
        return JSON.readTree(get(port, "/distributed-cache/stats").body())
                .path("sourceCalls")
                .asLong();
    }

    private static long databaseReads(int port) throws Exception {
        return JSON.readTree(get(port, "/distributed-cache/stats").body())
                .path("databaseReads")
                .asLong();
    }

    private static String base(int port) {
        return "http://127.0.0.1:" + port;
    }

    private static HttpResponse<String> get(int port, String path) throws Exception {
        return send(port, path, "GET", null);
    }

    private static HttpResponse<String> send(int port, String path, String method, String body)
            throws Exception {
        var builder =
                HttpRequest.newBuilder(URI.create(base(port) + path))
                        .timeout(Duration.ofSeconds(5));
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        return HTTP.send(
                builder.method(
                                method,
                                body == null
                                        ? HttpRequest.BodyPublishers.noBody()
                                        : HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void update(int port, String price, String currency, int expected)
            throws Exception {
        var response =
                send(
                        port,
                        "/products/1",
                        "PUT",
                        "{\"name\":\"Phone\",\"price\":\""
                                + price
                                + "\",\"currency\":\""
                                + currency
                                + "\",\"description\":\"Lab\",\"category\":{\"categoryName\":\"Electronics\",\"categoryGroup\":\"Devices\"}}");
        assertEquals(expected, response.statusCode(), response.body());
    }

    private void ready(int port) throws Exception {
        await(
                () -> {
                    assertTrue(
                            processes.stream().allMatch(Process::isAlive),
                            "Inspect target/hazelcast application logs");
                    try {
                        return get(port, "/q/health/ready").statusCode() == 200;
                    } catch (java.io.IOException failure) {
                        return false;
                    }
                },
                Duration.ofSeconds(45));
    }

    private static void await(Callable<Boolean> condition, Duration duration) throws Exception {
        long until = System.nanoTime() + duration.toNanos();
        while (System.nanoTime() < until) {
            if (condition.call()) {
                return;
            }
            Thread.sleep(100);
        }
        fail("Condition not reached within " + duration);
    }

    private static int port() throws Exception {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static GenericContainer<?> node(String alias, Network network, Path config) {
        return new GenericContainer<>("hazelcast/hazelcast:5.7.0")
                .withNetwork(network)
                .withNetworkAliases(alias)
                .withExposedPorts(5701)
                .withEnv("HAZELCAST_CONFIG", "/opt/hazelcast/hazelcast.yaml")
                .withEnv("JAVA_OPTS", "-XX:ActiveProcessorCount=2 -Xms256m -Xmx512m")
                .withCopyFileToContainer(
                        MountableFile.forHostPath(config), "/opt/hazelcast/hazelcast.yaml")
                .waitingFor(
                        Wait.forLogMessage(".*Members \\{size:3.*\\n", 1)
                                .withStartupTimeout(Duration.ofSeconds(90)));
    }

    private static String address(GenericContainer<?> member) {
        return member.getHost() + ":" + member.getMappedPort(5701);
    }

    private static GenericContainer<?> db() {
        return new GenericContainer<>("postgres:18.6")
                .withExposedPorts(5432)
                .withEnv("POSTGRES_DB", "workshop")
                .withEnv("POSTGRES_USER", "quarkus")
                .withEnv("POSTGRES_PASSWORD", "quarkus");
    }

    private static String jdbc(GenericContainer<?> db) {
        return "jdbc:postgresql://" + db.getHost() + ":" + db.getMappedPort(5432) + "/workshop";
    }

    private void launch(
            String module,
            String name,
            int port,
            GenericContainer<?> db,
            boolean initialize,
            String addresses,
            String cluster,
            KafkaContainer kafka,
            GenericContainer<?> rabbit,
            List<String> extra)
            throws Exception {
        var args =
                new ArrayList<>(
                        List.of(
                                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                "-Dtraining.auth.enabled=false",
                                "-Dmp.jwt.verify.publickey.location="
                                        + RegressionSecurity.publicKeyLocation(),
                                "-Dquarkus.http.port=" + port,
                                "-Dquarkus.datasource.jdbc.url=" + jdbc(db),
                                "-Dquarkus.hibernate-orm.schema-management.strategy="
                                        + (initialize ? "drop-and-create" : "none"),
                                "-Dtraining.cache.enabled=true",
                                "-Dtraining.cache.addresses=" + addresses,
                                "-Dtraining.cache.cluster=" + cluster,
                                "-Dtraining.cache.ttl-seconds=2",
                                "-Dkafka.bootstrap.servers=" + kafka.getBootstrapServers(),
                                "-Drabbitmq-host=" + rabbit.getHost(),
                                "-Drabbitmq-port=" + rabbit.getMappedPort(5672)));
        args.addAll(extra);
        args.add("-Dquarkus.otel.sdk.disabled=true");
        args.add("-jar");
        args.add(
                Path.of("..", module, "target", "quarkus-app", "quarkus-run.jar")
                        .toAbsolutePath()
                        .toString());
        processes.add(
                new ProcessBuilder(args)
                        .redirectErrorStream(true)
                        .redirectOutput(Path.of("target", "hazelcast", name + ".log").toFile())
                        .start());
    }
}
