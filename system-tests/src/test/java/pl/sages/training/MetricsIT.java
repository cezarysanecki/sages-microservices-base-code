package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hazelcast.config.Config;
import com.hazelcast.core.Hazelcast;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

class MetricsIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final List<Process> processes = new ArrayList<>();
    private String otlp;
    private String exported;

    @Test
    void actualPriceFlowExportsBoundedHistogramsTwoReplicasAndPrometheusAlertFiresAndResolves()
            throws Exception {
        Path dir = Path.of("target", "metrics");
        Files.createDirectories(dir);
        int hzPort = port();
        int a = port();
        int b = port();
        String cluster = "metrics-" + UUID.randomUUID();
        var cfg = new Config().setClusterName(cluster);
        cfg.getNetworkConfig()
                .setPort(hzPort)
                .setPortAutoIncrement(false)
                .getJoin()
                .getMulticastConfig()
                .setEnabled(false);
        cfg.setProperty("hazelcast.operation.thread.count", "2");
        cfg.setProperty("hazelcast.operation.generic.thread.count", "2");
        cfg.setProperty("hazelcast.io.thread.count", "2");
        cfg.setProperty("hazelcast.event.thread.count", "2");
        var member = Hazelcast.newHazelcastInstance(cfg);
        String host;
        try (var socket = new DatagramSocket()) {
            socket.connect(InetAddress.getByName("1.1.1.1"), 53);
            host = socket.getLocalAddress().getHostAddress();
        }
        Path prometheus = dir.resolve("prometheus.yml");
        Path rules = dir.resolve("rules.yml");
        // Production five-minute windows and one-minute hold are separately tested by promtool.
        Files.writeString(
                rules,
                Files.readString(Path.of("..", "otel", "rules.yml"))
                        .replace("[5m]", "[20s]")
                        .replace("for: 1m", "for: 3s"));
        Files.writeString(
                prometheus,
                """
                global:
                  scrape_interval: 1s
                  evaluation_interval: 1s
                scrape_configs:
                  - job_name: otel-collector
                    scrape_protocols: [OpenMetricsText1.0.0]
                    honor_labels: true
                    static_configs:
                      - targets: [otel-collector:8889]
                rule_files: [/etc/prometheus/rules.yml]
                """);
        try (var network = Network.newNetwork();
                var jaeger =
                        new GenericContainer<>("cr.jaegertracing.io/jaegertracing/jaeger:2.21.0")
                                .withNetwork(network)
                                .withNetworkAliases("jaeger")
                                .withExposedPorts(16686)
                                .waitingFor(Wait.forHttp("/"));
                var collector =
                        new GenericContainer<>("otel/opentelemetry-collector-contrib:0.162.0")
                                .withNetwork(network)
                                .withNetworkAliases("otel-collector")
                                .withExposedPorts(4317, 8889, 13133)
                                .withCopyFileToContainer(
                                        MountableFile.forHostPath(
                                                Path.of("..", "otel", "collector.yaml")),
                                        "/conf/collector.yaml")
                                .withCommand("--config=/conf/collector.yaml")
                                .waitingFor(Wait.forHttp("/").forPort(13133));
                var db =
                        new GenericContainer<>("postgres:18.6")
                                .withExposedPorts(5432)
                                .withEnv("POSTGRES_DB", "workshop")
                                .withEnv("POSTGRES_USER", "quarkus")
                                .withEnv("POSTGRES_PASSWORD", "quarkus");
                var prom =
                        new GenericContainer<>("prom/prometheus:v3.15.0")
                                .withNetwork(network)
                                .withExposedPorts(9090)
                                .withCopyFileToContainer(
                                        MountableFile.forHostPath(prometheus),
                                        "/etc/prometheus/prometheus.yml")
                                .withCopyFileToContainer(
                                        MountableFile.forHostPath(rules),
                                        "/etc/prometheus/rules.yml")
                                .waitingFor(Wait.forHttp("/-/ready"))) {
            jaeger.start();
            collector.start();
            otlp = "http://" + collector.getHost() + ":" + collector.getMappedPort(4317);
            exported =
                    "http://"
                            + collector.getHost()
                            + ":"
                            + collector.getMappedPort(8889)
                            + "/metrics";
            db.start();
            launch("a", a, db, true, hzPort, cluster);
            launch("b", b, db, false, hzPort, cluster);
            var cache = member.<Long, String>getMap("product-prices");
            cache.clear();
            assertEquals(200, get(base(a) + "/products/1/price").statusCode());
            assertEquals(200, get(base(b) + "/products/1/price").statusCode());
            assertEquals(404, get(base(a) + "/products/999999/price").statusCode());
            await(
                    () ->
                            metric(
                                                    get(exported).body(),
                                                    "products_lookup_outcomes_total",
                                                    "outcome=\"success\"")
                                            == 2
                                    && metric(
                                                    get(exported).body(),
                                                    "products_lookup_outcomes_total",
                                                    "outcome=\"not_found\"")
                                            == 1,
                    Duration.ofSeconds(20));
            String metrics = get(exported).body();
            assertEquals(0, metric(metrics, "products_lookup_outcomes_total", "outcome=\"error\""));
            assertEquals(1, metric(metrics, "products_cache_requests_total", "result=\"hit\""));
            assertEquals(2, metric(metrics, "products_cache_requests_total", "result=\"miss\""));
            assertEquals(3, metric(metrics, "products_lookup_duration_milliseconds_count", ""));
            assertTrue(metrics.contains("products_lookup_duration_milliseconds_bucket"));
            assertTrue(metrics.contains("products_lookup_calls_total"));
            assertTrue(metrics.contains("instance=\"metrics-a\""));
            assertTrue(metrics.contains("instance=\"metrics-b\""));
            for (String line : metrics.lines().filter(l -> l.startsWith("products_")).toList()) {
                assertFalse(line.contains("productId"));
                assertFalse(line.contains("customerId"));
                assertFalse(line.contains("/products/1"));
            }
            Files.writeString(dir.resolve("raw-collector.prom"), metrics);
            prom.start();
            String server = "http://" + prom.getHost() + ":" + prom.getMappedPort(9090);
            await(
                    () -> {
                        var targets =
                                JSON.readTree(get(server + "/api/v1/targets").body())
                                        .path("data")
                                        .path("activeTargets");
                        return targets.size() == 1
                                && targets.findValuesAsText("health").stream()
                                        .allMatch("up"::equals);
                    },
                    Duration.ofSeconds(15));
            try (var pool = Executors.newSingleThreadExecutor()) {
                var running = new AtomicBoolean(true);
                var traffic =
                        pool.submit(
                                () -> {
                                    int n = 0;
                                    while (running.get()) {
                                        var response =
                                                get(
                                                        base(n++ % 2 == 0 ? a : b)
                                                                + "/products/1/price");
                                        assertTrue(
                                                response.statusCode() == 200
                                                        || response.statusCode() == 503);
                                        Thread.sleep(80);
                                    }
                                    return null;
                                });
                try {
                    await(
                            () ->
                                    value(server, "sli:products:availability:ratio5m") == 1.0
                                            && Double.isFinite(
                                                    value(server, "sli:products:latency:p95_5m")),
                            Duration.ofSeconds(15));
                    cache.put(1L, "invalid-json");
                    await(() -> firing(server), Duration.ofSeconds(20));
                    Files.writeString(
                            dir.resolve("firing.json"), get(server + "/api/v1/alerts").body());
                    cache.remove(1L);
                    await(
                            () ->
                                    !firing(server)
                                            && value(server, "sli:products:availability:ratio5m")
                                                    == 1.0,
                            Duration.ofSeconds(35));
                    Files.writeString(
                            dir.resolve("resolved.json"), get(server + "/api/v1/alerts").body());
                    Files.writeString(
                            dir.resolve("availability.json"),
                            query(server, "sli:products:availability:ratio5m").toPrettyString());
                    assertTrue(
                            metric(
                                            get(exported).body(),
                                            "products_lookup_outcomes_total",
                                            "outcome=\"error\"")
                                    > 0);
                } finally {
                    running.set(false);
                    traffic.get(10, TimeUnit.SECONDS);
                }
            }
            Files.writeString(
                    dir.resolve("evidence.txt"),
                    "PASS: actual Product flow; hit/miss; 404 excluded from technical errors;"
                        + " whole-operation histogram; finite labels; two application instances"
                        + " through one healthy Collector target; actual FIRING -> inactive after"
                        + " backend recovery. Integration windows 20 s / hold 3 s; production 5 m /"
                        + " hold 1 m separately validated by promtool.\n");
        } finally {
            for (var p : processes) {
                p.destroy();
                if (!p.waitFor(5, TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                }
            }
            member.shutdown();
        }
    }

    private void launch(
            String name,
            int port,
            GenericContainer<?> db,
            boolean initialize,
            int hzPort,
            String cluster)
            throws Exception {
        var args =
                new ArrayList<>(
                        List.of(
                                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                "-Dtraining.auth.enabled=false",
                                "-Dquarkus.otel.exporter.otlp.endpoint=" + otlp,
                                "-Dquarkus.otel.metric.export.interval=1s",
                                "-Dquarkus.otel.resource.attributes=service.instance.id=metrics-"
                                        + name,
                                "-Dmp.jwt.verify.publickey.location="
                                        + RegressionSecurity.publicKeyLocation(),
                                "-Dquarkus.http.port=" + port,
                                "-Dproducts.seed.count=5",
                                "-Dtraining.cache.enabled=true",
                                "-Dtraining.cache.addresses=127.0.0.1:" + hzPort,
                                "-Dtraining.cache.cluster=" + cluster,
                                "-Dquarkus.datasource.jdbc.url=jdbc:postgresql://"
                                        + db.getHost()
                                        + ":"
                                        + db.getMappedPort(5432)
                                        + "/workshop",
                                "-Dquarkus.hibernate-orm.schema-management.strategy="
                                        + (initialize ? "drop-and-create" : "none"),
                                "-jar",
                                Path.of(
                                                "..",
                                                "product-service",
                                                "target",
                                                "quarkus-app",
                                                "quarkus-run.jar")
                                        .toAbsolutePath()
                                        .toString()));
        processes.add(
                new ProcessBuilder(args)
                        .redirectErrorStream(true)
                        .redirectOutput(Path.of("target", "metrics", name + ".log").toFile())
                        .start());
        await(
                () -> {
                    assertTrue(
                            processes.stream().allMatch(Process::isAlive),
                            "Inspect target/metrics logs");
                    try {
                        return get(base(port) + "/q/health/ready").statusCode() == 200;
                    } catch (IOException absent) {
                        return false;
                    }
                },
                Duration.ofSeconds(40));
    }

    private static double metric(String text, String name, String labels) {
        return text.lines()
                .filter(l -> l.startsWith(name + "{") || l.startsWith(name + " "))
                .filter(l -> l.contains(labels))
                .mapToDouble(
                        l ->
                                Double.parseDouble(
                                        l.substring(
                                                        l.contains("}")
                                                                ? l.indexOf('}') + 1
                                                                : l.indexOf(' '))
                                                .trim()
                                                .split("\\s+")[0]))
                .sum();
    }

    private static double value(String base, String expression) throws Exception {
        var result = query(base, expression).path("data").path("result");
        return result.isEmpty()
                ? Double.NaN
                : Double.parseDouble(result.get(0).path("value").get(1).asText());
    }

    private static JsonNode query(String base, String expr) throws Exception {
        var response =
                get(
                        base
                                + "/api/v1/query?query="
                                + URLEncoder.encode(expr, StandardCharsets.UTF_8));
        assertEquals(200, response.statusCode());
        return JSON.readTree(response.body());
    }

    private static boolean firing(String base) throws Exception {
        for (var alert :
                JSON.readTree(get(base + "/api/v1/alerts").body()).path("data").path("alerts")) {
            if (alert.path("labels").path("alertname").asText().equals("ProductAvailabilityLow")
                    && alert.path("state").asText().equals("firing")) {
                return true;
            }
        }
        return false;
    }

    private static String base(int port) {
        return "http://127.0.0.1:" + port;
    }

    private static HttpResponse<String> get(String url) throws Exception {
        return HTTP.send(
                HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(5))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static int port() throws Exception {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static void await(Callable<Boolean> condition, Duration duration) throws Exception {
        long deadline = System.nanoTime() + duration.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.call()) {
                return;
            }
            Thread.sleep(150);
        }
        fail("Condition not reached within " + duration);
    }
}
