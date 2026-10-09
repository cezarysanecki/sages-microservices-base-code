package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;
import static pl.sages.training.ObservabilityStack.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

class TelemetryIT {
    private String jaegerUrl;
    private String metricsUrl;
    private List<String> configuration;

    @Test
    void tracesMetricsExemplarsLogsSamplingAndCollectorOutageUseActualApplicationFlow()
            throws Exception {
        try (var stack = new ObservabilityStack("telemetry")) {
            int grpc = port();
            int metrics = port();
            int health = port();
            Path promConfig = stack.dir.resolve("prometheus.yml");
            Files.writeString(
                    promConfig,
                    """
                    global:
                      scrape_interval: 1s
                    scrape_configs:
                      - job_name: otel-collector
                        scrape_protocols: [OpenMetricsText1.0.0]
                        honor_labels: true
                        static_configs:
                          - targets: [otel-collector:8889]
                    """);
            try (var jaeger =
                            new GenericContainer<>(
                                            "cr.jaegertracing.io/jaegertracing/jaeger:2.21.0")
                                    .withNetwork(stack.network)
                                    .withNetworkAliases("jaeger")
                                    .withExposedPorts(16686)
                                    .waitingFor(Wait.forHttp("/"));
                    var collector =
                            new GenericContainer<>("otel/opentelemetry-collector-contrib:0.162.0")
                                    .withNetwork(stack.network)
                                    .withNetworkAliases("otel-collector")
                                    .withExposedPorts(4317, 8889, 13133)
                                    .withCreateContainerCmdModifier(
                                            cmd ->
                                                    cmd.getHostConfig()
                                                            .withPortBindings(
                                                                    new PortBinding(
                                                                            Ports.Binding.bindPort(
                                                                                    grpc),
                                                                            new ExposedPort(4317)),
                                                                    new PortBinding(
                                                                            Ports.Binding.bindPort(
                                                                                    metrics),
                                                                            new ExposedPort(8889)),
                                                                    new PortBinding(
                                                                            Ports.Binding.bindPort(
                                                                                    health),
                                                                            new ExposedPort(
                                                                                    13133))))
                                    .withCopyFileToContainer(
                                            MountableFile.forHostPath(
                                                    Path.of("..", "otel", "collector.yaml")),
                                            "/conf/collector.yaml")
                                    .withCommand("--config=/conf/collector.yaml")
                                    .waitingFor(Wait.forHttp("/").forPort(13133));
                    var prom =
                            new GenericContainer<>("prom/prometheus:v3.15.0")
                                    .withNetwork(stack.network)
                                    .withExposedPorts(9090)
                                    .withCopyFileToContainer(
                                            MountableFile.forHostPath(promConfig),
                                            "/etc/prometheus/prometheus.yml")
                                    .withCommand(
                                            "--config.file=/etc/prometheus/prometheus.yml",
                                            "--enable-feature=exemplar-storage")
                                    .waitingFor(Wait.forHttp("/-/ready"))) {
                try {
                    jaeger.start();
                    collector.start();
                    jaegerUrl = "http://" + jaeger.getHost() + ":" + jaeger.getMappedPort(16686);
                    metricsUrl =
                            "http://"
                                    + collector.getHost()
                                    + ":"
                                    + collector.getMappedPort(8889)
                                    + "/metrics";
                    configuration =
                            List.of(
                                    "-Dquarkus.otel.exporter.otlp.endpoint=http://"
                                            + collector.getHost()
                                            + ":"
                                            + grpc,
                                    "-Dquarkus.otel.metric.export.interval=1s");
                    stack.startApps(configuration);
                    prom.start();
                    String promUrl = "http://" + prom.getHost() + ":" + prom.getMappedPort(9090);
                    await(
                            () -> {
                                var targets =
                                        JSON.readTree(get(promUrl + "/api/v1/targets").body())
                                                .path("data")
                                                .path("activeTargets");
                                return targets.size() == 1
                                        && targets.get(0).path("health").asText().equals("up");
                            },
                            Duration.ofSeconds(20));
                    String traceId = traceId();
                    assertStatus(200, flow(stack, traceId));
                    await(() -> completeTrace(trace(traceId)), Duration.ofSeconds(30));
                    var trace = trace(traceId);
                    verifyTree(trace);
                    Files.writeString(stack.dir.resolve("trace.json"), trace.toPrettyString());
                    await(
                            () -> {
                                var hits =
                                        stack.hits("trace.id", traceId).path("hits").path("hits");
                                Set<String> services = new HashSet<>();
                                hits.forEach(
                                        hit ->
                                                services.add(
                                                        hit.path("_source")
                                                                .path("service")
                                                                .path("name")
                                                                .asText()));
                                return services.containsAll(
                                        Set.of("api-gateway", "order-service", "product-service"));
                            },
                            Duration.ofSeconds(20));
                    Files.writeString(
                            stack.dir.resolve("trace-logs.json"),
                            stack.hits("trace.id", traceId).toPrettyString());
                    await(
                            () -> {
                                assertStatus(200, flow(stack, traceId));
                                String exported = openMetrics();
                                Files.writeString(stack.dir.resolve("metrics.prom"), exported);
                                return exported.contains("trace_id=\"" + traceId + "\"");
                            },
                            Duration.ofSeconds(20));
                    String rawMetrics = openMetrics();
                    assertTrue(rawMetrics.contains("products_lookup_duration_milliseconds_bucket"));
                    Files.writeString(stack.dir.resolve("metrics.prom"), rawMetrics);
                    // A fresh observation after the first scrape can be ingested as an exemplar.
                    assertStatus(200, flow(stack, traceId));
                    String exemplarQuery =
                            promUrl
                                    + "/api/v1/query_exemplars?query=products_lookup_duration_milliseconds_bucket"
                                    + "&start="
                                    + Instant.now().minusSeconds(60).getEpochSecond()
                                    + "&end="
                                    + Instant.now().plusSeconds(60).getEpochSecond();
                    await(
                            () -> {
                                assertStatus(200, flow(stack, traceId));
                                return get(exemplarQuery).body().contains(traceId);
                            },
                            Duration.ofSeconds(20));
                    Files.writeString(
                            stack.dir.resolve("exemplars.json"), get(exemplarQuery).body());
                    sampling(stack);
                    collectorOutage(stack, collector);
                } finally {
                    // Stop exporters while the Collector is still available.
                    for (var app : stack.apps) {
                        app.destroy();
                        if (!app.waitFor(5, TimeUnit.SECONDS)) {
                            app.destroyForcibly();
                        }
                    }
                    stack.apps.clear();
                    if (collector.isRunning()) {
                        Files.writeString(stack.dir.resolve("collector.log"), collector.getLogs());
                    }
                }
            }
        }
    }

    private void sampling(ObservabilityStack stack) throws Exception {
        stack.restartGateway(
                concat(
                        configuration,
                        List.of(
                                "-Dquarkus.otel.traces.sampler=parentbased_traceidratio",
                                "-Dquarkus.otel.traces.sampler.arg=0.10")));
        await(
                () ->
                        metric(
                                        openMetrics(),
                                        "products_lookup_outcomes_total",
                                        "outcome=\"success\"")
                                >= 2,
                Duration.ofSeconds(15));
        double before =
                metric(openMetrics(), "products_lookup_outcomes_total", "outcome=\"success\"");
        long started = Instant.now().toEpochMilli() * 1000;
        for (int n = 0; n < 150; n++) {
            assertStatus(200, flow(stack, null));
        }
        await(
                () ->
                        metric(
                                        openMetrics(),
                                        "products_lookup_outcomes_total",
                                        "outcome=\"success\"")
                                >= before + 150,
                Duration.ofSeconds(20));
        Thread.sleep(4000);
        var gatewayTraces = traces("api-gateway");
        var productTraces = traces("product-service");
        Files.writeString(
                stack.dir.resolve("sampled-gateway.json"), gatewayTraces.toPrettyString());
        Files.writeString(
                stack.dir.resolve("sampled-product.json"), productTraces.toPrettyString());
        Set<String> gatewayIds = relevant(gatewayTraces, started, "GET /gateway/");
        Set<String> productIds = relevant(productTraces, started, "GET /products/");
        assertTrue(
                gatewayIds.size() >= 3 && gatewayIds.size() <= 45,
                "Sampled gateway traces: " + gatewayIds.size());
        assertEquals(gatewayIds, productIds, "Downstream must inherit the sampling decision");
        Files.writeString(
                stack.dir.resolve("sampling.txt"),
                "requests=150; metricDelta="
                        + (metric(
                                        openMetrics(),
                                        "products_lookup_outcomes_total",
                                        "outcome=\"success\"")
                                - before)
                        + "; sampled="
                        + gatewayIds.size()
                        + "; downstreamSameSet=true\n");
        stack.restartGateway(configuration);
    }

    private void collectorOutage(ObservabilityStack stack, GenericContainer<?> collector)
            throws Exception {
        List<Double> baseline = new ArrayList<>();
        List<Double> outage = new ArrayList<>();
        for (int n = 0; n < 30; n++) {
            baseline.add(timedFlow(stack));
        }
        long rssBefore = rss(stack);
        stack.stop(collector);
        long end = System.nanoTime() + Duration.ofMinutes(1).toNanos();
        while (System.nanoTime() < end) {
            outage.add(timedFlow(stack));
            Thread.sleep(100);
        }
        long rssGrowth = rss(stack) - rssBefore;
        assertTrue(stack.apps.stream().allMatch(Process::isAlive));
        assertTrue(
                p95(outage) < Math.max(1500, p95(baseline) * 5),
                "p95 regression during Collector outage");
        assertTrue(rssGrowth < 160L * 1024, "JVM RSS growth in KiB: " + rssGrowth);
        long exportErrors = 0;
        for (var path :
                Files.list(stack.dir)
                        .filter(p -> p.getFileName().toString().matches(".*-\\d+\\.log"))
                        .toList()) {
            exportErrors +=
                    Files.readString(path)
                            .lines()
                            .filter(line -> line.contains("Failed to export"))
                            .count();
        }
        assertTrue(exportErrors < outage.size(), "Exporter reports batches, not every request");
        stack.start(collector);
        await(
                () -> {
                    try {
                        return get("http://"
                                                + collector.getHost()
                                                + ":"
                                                + collector.getMappedPort(13133))
                                        .statusCode()
                                == 200;
                    } catch (IOException starting) {
                        return false;
                    }
                },
                Duration.ofSeconds(20));
        String recovered = traceId();
        assertStatus(200, flow(stack, recovered));
        await(() -> completeTrace(trace(recovered)), Duration.ofSeconds(30));
        Files.writeString(
                stack.dir.resolve("outage.txt"),
                "durationSeconds=60; successes="
                        + outage.size()
                        + "; p95BaselineMs="
                        + p95(baseline)
                        + "; p95OutageMs="
                        + p95(outage)
                        + "; rssGrowthKiB="
                        + rssGrowth
                        + "; exportErrorBatches="
                        + exportErrors
                        + "; recoveredTrace="
                        + recovered
                        + "\n");
    }

    private static Set<String> relevant(JsonNode traces, long afterMicros, String operation) {
        Set<String> result = new HashSet<>();
        for (var trace : traces.path("data")) {
            for (var span : trace.path("spans")) {
                if (span.path("startTime").asLong() >= afterMicros
                        && span.path("operationName").asText().startsWith(operation)) {
                    result.add(trace.path("traceID").asText());
                }
            }
        }
        return result;
    }

    private JsonNode traces(String service) throws Exception {
        String query =
                "/api/v3/trace-summaries?query.serviceName="
                        + service
                        + "&query.searchDepth=1000&query.startTimeMin="
                        + URLEncoder.encode(
                                Instant.now().minusSeconds(3600).toString(), StandardCharsets.UTF_8)
                        + "&query.startTimeMax="
                        + URLEncoder.encode(
                                Instant.now().plusSeconds(60).toString(), StandardCharsets.UTF_8);
        var response = get(jaegerUrl + query);
        Files.writeString(
                Path.of("target", "telemetry", "search-" + service + ".json"), response.body());
        assertStatus(200, response);
        var result = JSON.createObjectNode();
        var data = result.putArray("data");
        for (String line : response.body().lines().toList()) {
            JsonNode chunk = JSON.readTree(line);
            for (var summary :
                    (chunk.has("result") ? chunk.path("result") : chunk).path("summaries")) {
                data.add(trace(summary.path("traceId").asText()));
            }
        }
        return result;
    }

    private JsonNode trace(String id) throws Exception {
        var response = get(jaegerUrl + "/api/traces/" + id);
        if (response.statusCode() == 404) {
            return JSON.createObjectNode();
        }
        assertStatus(200, response);
        return JSON.readTree(response.body()).path("data").path(0);
    }

    private static boolean completeTrace(JsonNode trace) {
        if (!trace.has("spans")) {
            return false;
        }
        Set<String> ids = new HashSet<>();
        Set<String> operations = new HashSet<>();
        trace.path("spans")
                .forEach(
                        span -> {
                            ids.add(span.path("spanID").asText());
                            operations.add(span.path("operationName").asText());
                        });
        if (!operations.containsAll(Set.of("gateway.forward", "product.cache.lookup"))) {
            return false;
        }
        for (var span : trace.path("spans")) {
            for (var reference : span.path("references")) {
                if (!reference.path("spanID").asText().equals("0123456789abcdef")
                        && !ids.contains(reference.path("spanID").asText())) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void verifyTree(JsonNode trace) {
        String clientId = "";
        String orderParent = "";
        Set<String> services = new HashSet<>();
        for (var process : trace.path("processes")) {
            services.add(process.path("serviceName").asText());
            assertTrue(process.path("tags").toString().contains("service.version"));
        }
        assertTrue(services.containsAll(Set.of("api-gateway", "order-service", "product-service")));
        for (var span : trace.path("spans")) {
            if (span.path("operationName").asText().equals("gateway.forward")) {
                clientId = span.path("spanID").asText();
            }
            if (span.path("operationName").asText().startsWith("GET /orders/price-preview/")) {
                orderParent = span.path("references").path(0).path("spanID").asText();
            }
            for (var tag : span.path("tags")) {
                assertFalse(
                        Set.of(
                                        "url.full",
                                        "url.query",
                                        "http.url",
                                        "db.statement",
                                        "db.query.text",
                                        "productId",
                                        "customerId")
                                .contains(tag.path("key").asText()));
            }
        }
        assertFalse(clientId.isEmpty());
        assertEquals(clientId, orderParent);
    }

    private String openMetrics() throws Exception {
        var response =
                HTTP.send(
                        HttpRequest.newBuilder(URI.create(metricsUrl))
                                .timeout(Duration.ofSeconds(5))
                                .header("Accept", "application/openmetrics-text; version=1.0.0")
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertStatus(200, response);
        return response.body();
    }

    private static HttpResponse<String> flow(ObservabilityStack stack, String traceId)
            throws Exception {
        var request =
                HttpRequest.newBuilder(
                                URI.create(
                                        "http://localhost:"
                                                + stack.gateway
                                                + "/gateway/order-service/orders/price-preview/1"))
                        .timeout(Duration.ofSeconds(5))
                        .header("X-Correlation-ID", UUID.randomUUID().toString());
        if (traceId != null) {
            request.header("traceparent", "00-" + traceId + "-0123456789abcdef-01");
        }
        return HTTP.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static double timedFlow(ObservabilityStack stack) throws Exception {
        long start = System.nanoTime();
        assertStatus(200, flow(stack, null));
        return (System.nanoTime() - start) / 1_000_000.0;
    }

    private static double metric(String text, String name, String labels) {
        return text.lines()
                .filter(line -> line.startsWith(name + "{") || line.startsWith(name + " "))
                .filter(line -> line.contains(labels))
                .mapToDouble(
                        line ->
                                Double.parseDouble(
                                        line.substring(
                                                        line.contains("}")
                                                                ? line.indexOf('}') + 1
                                                                : line.indexOf(' '))
                                                .trim()
                                                .split("\\s+")[0]))
                .sum();
    }

    private static long rss(ObservabilityStack stack) throws Exception {
        long sum = 0;
        for (var app : stack.apps) {
            sum +=
                    Files.readString(Path.of("/proc", String.valueOf(app.pid()), "status"))
                            .lines()
                            .filter(line -> line.startsWith("VmRSS:"))
                            .mapToLong(line -> Long.parseLong(line.trim().split("\\s+")[1]))
                            .sum();
        }
        return sum;
    }

    private static double p95(List<Double> values) {
        var sorted = values.stream().sorted().toList();
        return sorted.get((int) Math.ceil(sorted.size() * 0.95) - 1);
    }

    private static String traceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
