package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.MountableFile;

final class ObservabilityStack implements AutoCloseable {
    static final ObjectMapper JSON = new ObjectMapper();
    static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    final Path dir;
    final Network network = Network.newNetwork();
    final List<Process> apps = new ArrayList<>();
    final GenericContainer<?> db =
            new GenericContainer<>("postgres:18.6")
                    .withEnv("POSTGRES_DB", "orders")
                    .withEnv("POSTGRES_USER", "quarkus")
                    .withEnv("POSTGRES_PASSWORD", "quarkus")
                    .withExposedPorts(5432);
    final GenericContainer<?> consul =
            new GenericContainer<>("hashicorp/consul:2.0.4")
                    .withExposedPorts(8500)
                    .withCommand("agent", "-dev", "-client=0.0.0.0")
                    .waitingFor(Wait.forHttp("/v1/status/leader"));
    final KafkaContainer kafka = new KafkaContainer("apache/kafka:4.3.1");
    final GenericContainer<?> rabbit =
            new GenericContainer<>("rabbitmq:4.3.6-management")
                    .withExposedPorts(5672)
                    .waitingFor(Wait.forLogMessage(".*Server startup complete.*\\n", 1));
    final GenericContainer<?> search =
            new GenericContainer<>("opensearchproject/opensearch:3.9.0")
                    .withNetwork(network)
                    .withNetworkAliases("opensearch")
                    .withExposedPorts(9200)
                    .withEnv("discovery.type", "single-node")
                    .withEnv("DISABLE_INSTALL_DEMO_CONFIG", "true")
                    .withEnv("DISABLE_SECURITY_PLUGIN", "true")
                    .withEnv("OPENSEARCH_JAVA_OPTS", "-Xms512m -Xmx512m")
                    .waitingFor(
                            Wait.forHttp("/_cluster/health?wait_for_status=yellow")
                                    .withStartupTimeout(Duration.ofMinutes(2)));
    GenericContainer<?> fluent;
    GenericContainer<?> dashboards;
    int gateway;
    int order;
    int product;
    String host;

    ObservabilityStack(String name) throws Exception {
        dir = Path.of("target", name);
        Files.createDirectories(dir);
        try {
            try (var socket = new DatagramSocket()) {
                socket.connect(InetAddress.getByName("1.1.1.1"), 53);
                host = socket.getLocalAddress().getHostAddress();
            }
            Startables.deepStart(db, consul, kafka, rabbit, search).join();
            try (var connection =
                            DriverManager.getConnection(jdbc("orders"), "quarkus", "quarkus");
                    var statement = connection.createStatement()) {
                statement.execute("CREATE DATABASE products");
            }
            assertStatus(
                    201,
                    send(
                            searchUrl() + "/_plugins/_ism/policies/training-logs",
                            "PUT",
                            Files.readString(Path.of("..", "policy.json"))));
            assertStatus(
                    200,
                    send(
                            searchUrl() + "/_index_template/training-logs",
                            "PUT",
                            Files.readString(Path.of("..", "template.json"))));
            assertStatus(
                    200,
                    send(
                            searchUrl() + "/logs-microservices-000001",
                            "PUT",
                            "{\"aliases\":{\"logs-microservices\":{\"is_write_index\":true}}}"));
            fluent = collector(Path.of("..", "fluent-bit.conf"));
            fluent.start();
        } catch (Exception | AssertionError failure) {
            try {
                close();
            } catch (Exception cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    GenericContainer<?> collector(Path config) throws Exception {
        int tcp = port();
        int http = port();
        int metrics = port();
        return new GenericContainer<>("fluent/fluent-bit:5.1.3")
                .withNetwork(network)
                .withExposedPorts(4560, 9880, 2020)
                .withCreateContainerCmdModifier(
                        cmd ->
                                cmd.getHostConfig()
                                        .withPortBindings(
                                                new PortBinding(
                                                        Ports.Binding.bindPort(tcp),
                                                        new ExposedPort(4560)),
                                                new PortBinding(
                                                        Ports.Binding.bindPort(http),
                                                        new ExposedPort(9880)),
                                                new PortBinding(
                                                        Ports.Binding.bindPort(metrics),
                                                        new ExposedPort(2020))))
                .withCopyFileToContainer(MountableFile.forHostPath(config), "/conf/fluent-bit.conf")
                .withCommand("-c", "/conf/fluent-bit.conf")
                .waitingFor(Wait.forHttp("/api/v1/metrics/prometheus").forPort(2020));
    }

    void startApps(List<String> extra) throws Exception {
        product = port();
        order = port();
        gateway = port();
        launch("product-service", product, "products", extra);
        launch(
                "order-service",
                order,
                "orders",
                concat(
                        extra,
                        List.of(
                                "-Dquarkus.rest-client.product-price-api.url=http://localhost:"
                                        + product)));
        await(
                () ->
                        JSON.readTree(
                                                        get(consulUrl()
                                                                        + "/v1/health/service/order-service?passing=true")
                                                                .body())
                                                .size()
                                        == 1
                                && JSON.readTree(
                                                        get(consulUrl()
                                                                        + "/v1/health/service/product-service?passing=true")
                                                                .body())
                                                .size()
                                        == 1,
                Duration.ofSeconds(20));
        launch("api-gateway", gateway, null, extra);
    }

    void restartGateway(List<String> extra) throws Exception {
        var old = apps.remove(apps.size() - 1);
        terminate(old);
        launch("api-gateway", gateway, null, extra);
    }

    private void launch(String module, int port, String database, List<String> extra)
            throws Exception {
        var args =
                new ArrayList<>(
                        List.of(
                                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                "-Xmx256m",
                                "-Dquarkus.http.port=" + port,
                                "-Dquarkus.http.host=0.0.0.0",
                                "-Dtraining.auth.enabled=false",
                                "-Dmp.jwt.verify.publickey.location="
                                        + RegressionSecurity.publicKeyLocation(),
                                "-Dquarkus.log.socket.enabled=true",
                                "-Dquarkus.log.socket.endpoint="
                                        + fluent.getHost()
                                        + ":"
                                        + fluent.getMappedPort(4560),
                                "-Dservice.registration.enabled=true",
                                "-Dservice.registration.host=" + host,
                                "-Dservice.registration.consul-url=" + consulUrl(),
                                "-Dquarkus.rest-client.consul-service-discovery.url=" + consulUrl(),
                                "-Dproducts.seed.count=5",
                                "-Dkafka.bootstrap.servers=" + kafka.getBootstrapServers(),
                                "-Drabbitmq-host=" + rabbit.getHost(),
                                "-Drabbitmq-port=" + rabbit.getMappedPort(5672)));
        if (database != null) {
            args.add("-Dquarkus.datasource.jdbc.url=" + jdbc(database));
        }
        args.addAll(extra);
        args.addAll(
                List.of(
                        "-jar",
                        Path.of("..", module, "target", "quarkus-app", "quarkus-run.jar")
                                .toAbsolutePath()
                                .toString()));
        Path log = dir.resolve(module + "-" + port + ".log");
        var process =
                new ProcessBuilder(args)
                        .redirectErrorStream(true)
                        .redirectOutput(log.toFile())
                        .start();
        apps.add(process);
        await(
                () -> {
                    assertTrue(process.isAlive(), Files.readString(log));
                    try {
                        return get("http://localhost:" + port + "/q/health/ready").statusCode()
                                == 200;
                    } catch (IOException starting) {
                        return false;
                    }
                },
                Duration.ofSeconds(50));
    }

    HttpResponse<String> flow(String correlation) throws Exception {
        return HTTP.send(
                HttpRequest.newBuilder(
                                URI.create(
                                        "http://localhost:"
                                                + gateway
                                                + "/gateway/order-service/orders/price-preview/1"))
                        .timeout(Duration.ofSeconds(5))
                        .header("X-Correlation-ID", correlation)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    JsonNode hits(String field, String value) throws Exception {
        assertStatus(200, send(searchUrl() + "/logs-microservices/_refresh", "POST", "{}"));
        var response =
                send(
                        searchUrl() + "/logs-microservices/_search",
                        "POST",
                        JSON.writeValueAsString(
                                Map.of(
                                        "size",
                                        100,
                                        "track_total_hits",
                                        true,
                                        "query",
                                        Map.of("term", Map.of(field, value)))));
        assertStatus(200, response);
        return JSON.readTree(response.body());
    }

    long count(String field, String value) throws Exception {
        return hits(field, value).path("hits").path("total").path("value").asLong();
    }

    void demo(GenericContainer<?> input, String correlation, String message, int serial)
            throws Exception {
        assertStatus(201, demoResult(input, correlation, message, serial));
    }

    HttpResponse<String> demoResult(
            GenericContainer<?> input, String correlation, String message, int serial)
            throws Exception {
        String json =
                JSON.writeValueAsString(
                        Map.of(
                                "@timestamp",
                                Instant.now().toString(),
                                "service.name",
                                "demo",
                                "log.level",
                                "INFO",
                                "correlation.id",
                                correlation,
                                "message",
                                message + serial,
                                "random-field-must-disappear",
                                "secret"));
        return send(
                "http://" + input.getHost() + ":" + input.getMappedPort(9880) + "/demo",
                "POST",
                json);
    }

    void stop(GenericContainer<?> container) {
        container
                .getDockerClient()
                .stopContainerCmd(container.getContainerId())
                .withTimeout(1)
                .exec();
    }

    void start(GenericContainer<?> container) {
        container.getDockerClient().startContainerCmd(container.getContainerId()).exec();
    }

    String searchUrl() {
        return "http://" + search.getHost() + ":" + search.getMappedPort(9200);
    }

    String consulUrl() {
        return "http://" + consul.getHost() + ":" + consul.getMappedPort(8500);
    }

    String jdbc(String database) {
        return "jdbc:postgresql://" + db.getHost() + ":" + db.getMappedPort(5432) + "/" + database;
    }

    static HttpResponse<String> get(String url) throws Exception {
        return send(url, "GET", null);
    }

    static HttpResponse<String> send(String url, String method, String body) throws Exception {
        return HTTP.send(
                HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/json")
                        .method(
                                method,
                                body == null
                                        ? HttpRequest.BodyPublishers.noBody()
                                        : HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    static void assertStatus(int status, HttpResponse<String> response) {
        assertEquals(status, response.statusCode(), response.body());
    }

    static void await(Callable<Boolean> condition, Duration timeout) throws Exception {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.call()) {
                return;
            }
            Thread.sleep(250);
        }
        fail("Condition not reached within " + timeout);
    }

    static int port() throws Exception {
        // Allocate below Linux's ephemeral range so Docker cannot select an application port
        // while a different service JVM is still starting.
        for (int attempt = 0; attempt < 100; attempt++) {
            int candidate = ThreadLocalRandom.current().nextInt(15000, 30000);
            try (var socket = new ServerSocket(candidate)) {
                return socket.getLocalPort();
            } catch (IOException occupied) {
                // Try a different port; never terminate a process that owns one.
            }
        }
        throw new IOException("No free application port in 15000..29999");
    }

    static List<String> concat(List<String> first, List<String> second) {
        var result = new ArrayList<>(first);
        result.addAll(second);
        return result;
    }

    private static void terminate(Process process) throws Exception {
        process.destroy();
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            assertTrue(process.waitFor(5, TimeUnit.SECONDS));
        }
    }

    public void close() throws Exception {
        for (var app : apps) {
            terminate(app);
        }
        if (dashboards != null) {
            dashboards.close();
        }
        if (fluent != null) {
            if (fluent.isRunning()) {
                Files.writeString(dir.resolve("fluent.log"), fluent.getLogs());
            }
            fluent.close();
        }
        search.close();
        rabbit.close();
        kafka.close();
        consul.close();
        db.close();
        network.close();
    }
}
