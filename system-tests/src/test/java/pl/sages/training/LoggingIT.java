package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;
import static pl.sages.training.ObservabilityStack.*;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

class LoggingIT {
    @Test
    void correlatedApplicationsHaveSchemaRolloverDashboardsAndBoundedOutageBehavior()
            throws Exception {
        try (var stack = new ObservabilityStack("logging")) {
            stack.startApps(List.of("-Dquarkus.otel.sdk.disabled=true"));
            assertStatus(200, stack.flow("flow-35"));
            await(() -> hasAllServices(stack, "correlation.id", "flow-35"), Duration.ofSeconds(30));
            var hits = stack.hits("correlation.id", "flow-35");
            Files.writeString(stack.dir.resolve("correlated.json"), hits.toPrettyString());
            for (var hit : hits.path("hits").path("hits")) {
                var source = hit.path("_source");
                assertFalse(source.path("@timestamp").asText().isBlank());
                assertFalse(source.path("log").path("level").asText().isBlank());
                assertFalse(source.has("Authorization"));
            }
            var invalid = stack.flow("!".repeat(90));
            assertStatus(200, invalid);
            String generated = invalid.headers().firstValue("X-Correlation-ID").orElseThrow();
            assertTrue(generated.matches("[A-Za-z0-9._-]{1,64}"));
            await(() -> hasAllServices(stack, "correlation.id", generated), Duration.ofSeconds(15));

            stack.demo(stack.fluent, "allowlist-35", "allowlist ", 1);
            await(() -> stack.count("correlation.id", "allowlist-35") == 1, Duration.ofSeconds(15));
            assertFalse(
                    stack.hits("correlation.id", "allowlist-35")
                            .path("hits")
                            .path("hits")
                            .get(0)
                            .path("_source")
                            .has("random-field-must-disappear"));
            var mappings =
                    JSON.readTree(get(stack.searchUrl() + "/logs-microservices-*/_mapping").body())
                            .elements()
                            .next()
                            .path("mappings");
            assertFalse(mappings.path("dynamic").asBoolean());
            assertEquals(
                    "date", mappings.path("properties").path("@timestamp").path("type").asText());
            assertEquals(
                    "keyword",
                    mappings.path("properties")
                            .path("correlation")
                            .path("properties")
                            .path("id")
                            .path("type")
                            .asText());
            assertFalse(mappings.toString().contains("random-field"));
            String ism =
                    stack.searchUrl()
                            + "/_plugins/_ism/explain/logs-microservices-000001?show_policy=true";
            await(() -> get(ism).body().contains("training-logs"), Duration.ofSeconds(20));
            Files.writeString(stack.dir.resolve("ism.json"), get(ism).body());
            assertStatus(
                    200, send(stack.searchUrl() + "/logs-microservices/_rollover", "POST", "{}"));
            stack.demo(stack.fluent, "rollover-35", "new write index ", 1);
            await(() -> stack.count("correlation.id", "rollover-35") == 1, Duration.ofSeconds(15));
            assertEquals(
                    "logs-microservices-000002",
                    stack.hits("correlation.id", "rollover-35")
                            .path("hits")
                            .path("hits")
                            .get(0)
                            .path("_index")
                            .asText());
            verifyDashboards(stack);

            var baseline = traffic(stack, 30, "baseline-35");
            await(
                    () -> hasAllServices(stack, "correlation.id", "baseline-35"),
                    Duration.ofSeconds(15));
            stack.stop(stack.fluent);
            var outage = traffic(stack, 80, "collector-down-35");
            stack.start(stack.fluent);
            await(
                    () -> {
                        assertStatus(200, stack.flow("collector-recovered-35"));
                        return hasAllServices(stack, "correlation.id", "collector-recovered-35");
                    },
                    Duration.ofSeconds(45));
            long received = stack.count("correlation.id", "collector-down-35");
            assertTrue(received < 320, "Collector outage should show observable loss: " + received);
            assertTrue(
                    p95(outage) < Math.max(1500, p95(baseline) * 5), "Business latency degraded");
            verifyBackendBufferAndRetry(stack);
            String overflow = verifyOverflow(stack);
            Files.writeString(
                    stack.dir.resolve("evidence.txt"),
                    "PASS: three real services/correlation, invalid header sanitized, allowlist,"
                            + " schema, ISM, rollover and Dashboards; collector unavailable: "
                            + received
                            + "/320 records, "
                            + "HTTP 100% success, p95 baseline="
                            + p95(baseline)
                            + "ms outage="
                            + p95(outage)
                            + "ms; backend retry and filesystem buffering recovered20/20; "
                            + overflow
                            + "\n");
        }
    }

    private static void verifyDashboards(ObservabilityStack stack) throws Exception {
        stack.dashboards =
                new GenericContainer<>("opensearchproject/opensearch-dashboards:3.9.0")
                        .withNetwork(stack.network)
                        .withEnv("OPENSEARCH_HOSTS", "[\"http://opensearch:9200\"]")
                        .withEnv("DISABLE_SECURITY_DASHBOARDS_PLUGIN", "true")
                        .withExposedPorts(5601)
                        .waitingFor(
                                Wait.forHttp("/api/status")
                                        .withStartupTimeout(Duration.ofMinutes(2)));
        stack.dashboards.start();
        String dashboard =
                "http://" + stack.dashboards.getHost() + ":" + stack.dashboards.getMappedPort(5601);
        String url = dashboard + "/api/saved_objects/index-pattern/training-logs";
        var request =
                HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(15))
                        .header("Content-Type", "application/json")
                        .header("osd-xsrf", "true")
                        .POST(
                                HttpRequest.BodyPublishers.ofString(
                                        "{\"attributes\":{\"title\":\"logs-microservices-*\","
                                                + "\"timeFieldName\":\"@timestamp\"}}"))
                        .build();
        var pattern = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        assertStatus(200, pattern);
        assertStatus(200, get(url));
        Files.writeString(stack.dir.resolve("dashboards-pattern.json"), pattern.body());
    }

    private static void verifyBackendBufferAndRetry(ObservabilityStack stack) throws Exception {
        stack.search.getDockerClient().pauseContainerCmd(stack.search.getContainerId()).exec();
        try {
            for (int i = 0; i < 20; i++) {
                stack.demo(stack.fluent, "backend-down-35", "numbered ", i);
            }
            await(
                    () ->
                            counter(
                                            get(metricsUrl(stack.fluent)).body(),
                                            "fluentbit_output_retries_total")
                                    > 0,
                    Duration.ofSeconds(15));
            Files.writeString(
                    stack.dir.resolve("buffer-metrics.prom"), get(metricsUrl(stack.fluent)).body());
            Files.writeString(
                    stack.dir.resolve("buffer-storage.json"),
                    get("http://"
                                    + stack.fluent.getHost()
                                    + ":"
                                    + stack.fluent.getMappedPort(2020)
                                    + "/api/v1/storage")
                            .body());
        } finally {
            stack.search
                    .getDockerClient()
                    .unpauseContainerCmd(stack.search.getContainerId())
                    .exec();
        }
        await(() -> stack.count("correlation.id", "backend-down-35") == 20, Duration.ofSeconds(50));
    }

    private static String verifyOverflow(ObservabilityStack stack) throws Exception {
        Path small = stack.dir.resolve("fluent-small.conf");
        Files.writeString(
                small, Files.readString(Path.of("..", "fluent-bit.conf")).replace("100M", "1M"));
        int sent = 2500;
        int accepted = 0;
        int rejected = 0;
        try (var limited = stack.collector(small)) {
            limited.start();
            stack.search.getDockerClient().pauseContainerCmd(stack.search.getContainerId()).exec();
            try {
                String padding = "x".repeat(2200);
                for (int i = 0; i < sent; i++) {
                    var response = stack.demoResult(limited, "overflow-35", padding, i);
                    assertTrue(
                            response.statusCode() == 201 || response.statusCode() == 400,
                            response.body());
                    if (response.statusCode() == 201) {
                        accepted++;
                    } else {
                        rejected++;
                    }
                }
                Files.writeString(
                        stack.dir.resolve("overflow-metrics.prom"),
                        get(metricsUrl(limited)).body());
            } finally {
                stack.search
                        .getDockerClient()
                        .unpauseContainerCmd(stack.search.getContainerId())
                        .exec();
            }
            final int receivedByInput = accepted;
            await(
                    () -> {
                        String stats = get(metricsUrl(limited)).body();
                        return counter(stats, "fluentbit_output_proc_records_total")
                                        + counter(stats, "fluentbit_output_dropped_records_total")
                                >= receivedByInput;
                    },
                    Duration.ofSeconds(50));
            long retained = stack.count("correlation.id", "overflow-35");
            assertTrue(
                    retained < accepted || rejected > 0,
                    "Overflow must show loss or ingestion rejection");
            Files.writeString(
                    stack.dir.resolve("overflow-drained-metrics.prom"),
                    get(metricsUrl(limited)).body());
            Files.writeString(stack.dir.resolve("overflow-fluent.log"), limited.getLogs());
            return "controlled1MB overflow after drain retained="
                    + retained
                    + "/"
                    + accepted
                    + " accepted, "
                    + rejected
                    + " rejected, sent="
                    + sent
                    + " (normal100MB)";
        }
    }

    static boolean hasAllServices(ObservabilityStack stack, String field, String id)
            throws Exception {
        var services = new HashSet<String>();
        for (var hit : stack.hits(field, id).path("hits").path("hits")) {
            services.add(hit.path("_source").path("service").path("name").asText());
        }
        return services.containsAll(List.of("api-gateway", "order-service", "product-service"));
    }

    static String metricsUrl(GenericContainer<?> collector) {
        return "http://"
                + collector.getHost()
                + ":"
                + collector.getMappedPort(2020)
                + "/api/v1/metrics/prometheus";
    }

    static double counter(String text, String name) {
        return text.lines()
                .filter(line -> line.startsWith(name + "{"))
                .mapToDouble(line -> Double.parseDouble(line.split(" ")[1]))
                .sum();
    }

    static List<Long> traffic(ObservabilityStack stack, int count, String id) throws Exception {
        var times = new ArrayList<Long>();
        for (int i = 0; i < count; i++) {
            long start = System.nanoTime();
            assertStatus(200, stack.flow(id));
            times.add((System.nanoTime() - start) / 1_000_000);
        }
        return times;
    }

    static long p95(List<Long> samples) {
        return samples.stream().sorted().toList().get((int) Math.ceil(samples.size() * .95) - 1);
    }
}
