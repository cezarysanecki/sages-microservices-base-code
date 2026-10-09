package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;

class ConfigurationIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private static final Path LOG = Path.of("target", "configuration");
    private final List<Process> processes = new ArrayList<>();
    private final StringBuilder evidence = new StringBuilder();

    @Test
    void actualSourcePrecedenceStartupSnapshotsAndRequiredSourceOutagesAreVisible()
            throws Exception {
        Files.createDirectories(LOG);
        try (var db =
                        new GenericContainer<>("postgres:18.6")
                                .withEnv("POSTGRES_DB", "workshop")
                                .withEnv("POSTGRES_USER", "quarkus")
                                .withEnv("POSTGRES_PASSWORD", "quarkus")
                                .withExposedPorts(5432);
                var consul =
                        new GenericContainer<>("hashicorp/consul:2.0.4")
                                .withExposedPorts(8500)
                                .withCommand("agent", "-dev", "-client=0.0.0.0")
                                .waitingFor(Wait.forHttp("/v1/status/leader"));
                var kafka = new KafkaContainer("apache/kafka:4.3.1");
                var rabbit =
                        new GenericContainer<>("rabbitmq:4.3.6-management")
                                .withExposedPorts(5672)
                                .waitingFor(
                                        Wait.forLogMessage(".*Server startup complete.*\\n", 1))) {
            Startables.deepStart(db, consul, kafka, rabbit).join();
            int port = port();
            String consulUrl = "http://" + consul.getHost() + ":" + consul.getMappedPort(8500);
            Path file = LOG.resolve("customer.properties").toAbsolutePath();
            Files.writeString(file, "config_ordinal=250\ndisallowedCustomerId=101\n");
            try {
                var app =
                        launch(
                                "default", port, db, consul, kafka, rabbit, null, "prod", Map.of(),
                                List.of(), true);
                view(port, 0, "default");
                assertEquals(200, create(port, 101, false).statusCode());
                stop(app);
                app =
                        launch(
                                "file", port, db, consul, kafka, rabbit, file, "prod", Map.of(),
                                List.of(), false);
                assertEquals(250, view(port, 101, "file").path("ordinal").asInt());
                blocked(port, 101);
                stop(app);
                putKv(consulUrl, "202");
                app =
                        launch(
                                "consul",
                                port,
                                db,
                                consul,
                                kafka,
                                rabbit,
                                file,
                                "prod,config-consul",
                                Map.of(),
                                List.of(),
                                false);
                assertEquals(270, view(port, 202, "consul").path("ordinal").asInt());
                blocked(port, 202);
                putKv(consulUrl, "303");
                view(port, 202, "consul-after-kv-update");
                blocked(port, 202);
                assertEquals(200, create(port, 303, false).statusCode());
                stop(app);
                app =
                        launch(
                                "consul-restart",
                                port,
                                db,
                                consul,
                                kafka,
                                rabbit,
                                file,
                                "prod,config-consul",
                                Map.of(),
                                List.of(),
                                false);
                view(port, 303, "consul-restart");
                blocked(port, 303);
                consul.getDockerClient().pauseContainerCmd(consul.getContainerId()).exec();
                try {
                    view(port, 303, "running-during-consul-outage");
                    blocked(port, 303);
                    var failed =
                            launchFailed(
                                    "consul-unavailable-start",
                                    port(),
                                    db,
                                    consul,
                                    kafka,
                                    rabbit,
                                    file,
                                    "prod,config-consul",
                                    List.of());
                    assertTrue(failed.contains("Failed to start application"), failed);
                } finally {
                    consul.getDockerClient().unpauseContainerCmd(consul.getContainerId()).exec();
                }
                stop(app);
                app =
                        launch(
                                "environment",
                                port,
                                db,
                                consul,
                                kafka,
                                rabbit,
                                file,
                                "prod,config-consul",
                                Map.of("DISALLOWEDCUSTOMERID", "404"),
                                List.of(),
                                false);
                assertEquals(300, view(port, 404, "environment").path("ordinal").asInt());
                blocked(port, 404);
                stop(app);
                Files.writeString(file, "config_ordinal=250\ndisallowedCustomerId=-1\n");
                assertTrue(
                        launchFailed(
                                        "invalid-policy",
                                        port(),
                                        db,
                                        consul,
                                        kafka,
                                        rabbit,
                                        file,
                                        "prod",
                                        List.of())
                                .contains("disallowedCustomerId"));
                Files.writeString(file, "config_ordinal=250\ndisallowedCustomerId=101\n");
                sql(
                        db,
                        "CREATE TABLE configuration(configuration_key varchar(255) PRIMARY"
                                + " KEY,configuration_value varchar(255) NOT NULL)");
                sql(db, "INSERT INTO configuration VALUES('disallowedCustomerId','505')");
                app =
                        launch(
                                "jdbc",
                                port,
                                db,
                                consul,
                                kafka,
                                rabbit,
                                file,
                                "prod,config-jdbc",
                                Map.of(),
                                List.of(),
                                false);
                assertTrue(view(port, 505, "jdbc").path("ordinal").asInt() > 250);
                blocked(port, 505);
                sql(
                        db,
                        "UPDATE configuration SET configuration_value='606' WHERE"
                                + " configuration_key='disallowedCustomerId'");
                view(port, 505, "jdbc-after-update");
                blocked(port, 505);
                stop(app);
                app =
                        launch(
                                "jdbc-restart",
                                port,
                                db,
                                consul,
                                kafka,
                                rabbit,
                                file,
                                "prod,config-jdbc",
                                Map.of(),
                                List.of(),
                                false);
                view(port, 606, "jdbc-restart");
                blocked(port, 606);
                stop(app);
                app =
                        launch(
                                "jdbc-live-source",
                                port,
                                db,
                                consul,
                                kafka,
                                rabbit,
                                file,
                                "prod,config-jdbc",
                                Map.of(),
                                List.of("-Dquarkus.config.source.jdbc.cache=false"),
                                false);
                sql(
                        db,
                        "UPDATE configuration SET configuration_value='707' WHERE"
                                + " configuration_key='disallowedCustomerId'");
                var live = view(port, 606, "jdbc-live-source-after-update");
                assertEquals("707", live.path("currentSourceValue").asText());
                blocked(port, 606);
                Files.writeString(LOG.resolve("evidence.txt"), evidence.toString());
            } finally {
                for (var app : processes) {
                    stop(app);
                }
            }
        }
    }

    private JsonNode view(int port, long expected, String label) throws Exception {
        var response = send(port, "/configuration/customer-policy", null);
        assertEquals(200, response.statusCode(), response.body());
        var view = JSON.readTree(response.body());
        assertEquals(expected, view.path("appliedValue").asLong());
        assertTrue(view.path("requiresRestart").asBoolean());
        evidence.append(label).append(": ").append(response.body()).append('\n');
        return view;
    }

    private void blocked(int port, long customer) throws Exception {
        assertEquals(403, create(port, customer, false).statusCode());
        assertEquals(403, create(port, customer, true).statusCode());
    }

    private static HttpResponse<String> create(int port, long customer, boolean event)
            throws Exception {
        return send(port, event ? "/v2/orders" : "/orders", "{\"customerId\":" + customer + "}");
    }

    private static HttpResponse<String> send(int port, String path, String body) throws Exception {
        var request =
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                        .timeout(Duration.ofSeconds(3));
        if (body == null) {
            request.GET();
        } else {
            request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private Process launch(
            String name,
            int port,
            GenericContainer<?> db,
            GenericContainer<?> consul,
            KafkaContainer kafka,
            GenericContainer<?> rabbit,
            Path file,
            String profile,
            Map<String, String> env,
            List<String> extras,
            boolean initialize)
            throws Exception {
        var app =
                start(
                        name,
                        port,
                        db,
                        consul,
                        kafka,
                        rabbit,
                        file,
                        profile,
                        env,
                        extras,
                        initialize);
        long deadline = System.nanoTime() + Duration.ofSeconds(35).toNanos();
        while (System.nanoTime() < deadline) {
            assertTrue(app.isAlive(), Files.readString(LOG.resolve(name + ".log")));
            try {
                if (send(port, "/q/health/ready", null).statusCode() == 200) {
                    return app;
                }
            } catch (java.io.IOException transientFailure) {
            }
            Thread.sleep(100);
        }
        fail("Startup timeout " + name);
        return app;
    }

    private String launchFailed(
            String name,
            int port,
            GenericContainer<?> db,
            GenericContainer<?> consul,
            KafkaContainer kafka,
            GenericContainer<?> rabbit,
            Path file,
            String profile,
            List<String> extras)
            throws Exception {
        var app =
                start(
                        name, port, db, consul, kafka, rabbit, file, profile, Map.of(), extras,
                        false);
        assertTrue(app.waitFor(15, TimeUnit.SECONDS), "Expected bounded bootstrap failure " + name);
        assertNotEquals(0, app.exitValue());
        return Files.readString(LOG.resolve(name + ".log"));
    }

    private Process start(
            String name,
            int port,
            GenericContainer<?> db,
            GenericContainer<?> consul,
            KafkaContainer kafka,
            GenericContainer<?> rabbit,
            Path file,
            String profile,
            Map<String, String> env,
            List<String> extras,
            boolean initialize)
            throws Exception {
        var args =
                new ArrayList<>(
                        List.of(
                                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                "-Dquarkus.profile=" + profile,
                                "-Dquarkus.http.port=" + port,
                                "-Dtraining.auth.enabled=false",
                                "-Dmp.jwt.verify.publickey.location="
                                        + RegressionSecurity.publicKeyLocation(),
                                "-Dquarkus.datasource.jdbc.url=" + jdbc(db),
                                "-Dquarkus.config.source.jdbc.url=" + jdbc(db),
                                "-Dquarkus.hibernate-orm.schema-management.strategy="
                                        + (initialize ? "drop-and-create" : "none"),
                                "-Dquarkus.consul-config.agent.host-port="
                                        + consul.getHost()
                                        + ":"
                                        + consul.getMappedPort(8500),
                                "-Dkafka.bootstrap.servers=" + kafka.getBootstrapServers(),
                                "-Drabbitmq-host=" + rabbit.getHost(),
                                "-Drabbitmq-port=" + rabbit.getMappedPort(5672)));
        if (file != null) {
            args.add("-Dquarkus.config.locations=" + file.toUri());
        }
        args.addAll(extras);
        args.addAll(
                List.of(
                        "-Dquarkus.otel.sdk.disabled=true",
                        "-jar",
                        Path.of("..", "order-service", "target", "quarkus-app", "quarkus-run.jar")
                                .toAbsolutePath()
                                .toString()));
        var builder =
                new ProcessBuilder(args)
                        .redirectErrorStream(true)
                        .redirectOutput(LOG.resolve(name + ".log").toFile());
        builder.environment().remove("DISALLOWEDCUSTOMERID");
        builder.environment().putAll(env);
        var app = builder.start();
        processes.add(app);
        return app;
    }

    private static void putKv(String base, String value) throws Exception {
        assertEquals(
                200,
                HTTP.send(
                                HttpRequest.newBuilder(
                                                URI.create(base + "/v1/kv/disallowedCustomerId"))
                                        .timeout(Duration.ofSeconds(3))
                                        .PUT(HttpRequest.BodyPublishers.ofString(value))
                                        .build(),
                                HttpResponse.BodyHandlers.ofString())
                        .statusCode());
    }

    private static String jdbc(GenericContainer<?> db) {
        return "jdbc:postgresql://" + db.getHost() + ":" + db.getMappedPort(5432) + "/workshop";
    }

    private static void sql(GenericContainer<?> db, String sql) throws Exception {
        try (var connection = DriverManager.getConnection(jdbc(db), "quarkus", "quarkus");
                var statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private static int port() throws Exception {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static void stop(Process app) throws Exception {
        if (!app.isAlive()) {
            return;
        }
        app.destroy();
        if (!app.waitFor(5, TimeUnit.SECONDS)) {
            app.destroyForcibly();
            assertTrue(app.waitFor(5, TimeUnit.SECONDS));
        }
    }
}
