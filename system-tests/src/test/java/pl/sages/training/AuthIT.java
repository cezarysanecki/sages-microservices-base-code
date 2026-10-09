package pl.sages.training;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.MountableFile;

class AuthIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final List<Process> processes = new ArrayList<>();
    private final Map<String, Integer> ports = new LinkedHashMap<>();
    private final boolean oidc = System.getProperty("training.auth.mode", "jwt").equals("oidc");
    private String issuer;
    private String keycloakUrl;
    private KeyPair key;

    @Test
    void actualServicesVerifyJwtRolesOwnersAndGatewayPropagation() throws Exception {
        Files.createDirectories(Path.of("target", "auth"));
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        key = generator.generateKeyPair();
        Path publicKey = Path.of("target", "auth", "public.pem").toAbsolutePath();
        Files.writeString(
                publicKey,
                "-----BEGIN PUBLIC KEY-----\n"
                        + Base64.getMimeEncoder(64, new byte[] {'\n'})
                                .encodeToString(key.getPublic().getEncoded())
                        + "\n-----END PUBLIC KEY-----\n");
        var testRealm = JSON.readTree(Files.readString(Path.of("..", "workshop-realm.json")));
        ((ObjectNode) testRealm).put("accessTokenLifespan", 10);
        Path testRealmPath = Path.of("target", "auth", "workshop-test.json");
        Files.writeString(testRealmPath, JSON.writeValueAsString(testRealm));
        try (var orderDb = db();
                var productDb = db();
                var paymentDb = db();
                var kafka = new KafkaContainer("apache/kafka:4.3.1");
                var rabbit =
                        new GenericContainer<>("rabbitmq:4.3.6-management")
                                .withExposedPorts(5672)
                                .waitingFor(
                                        Wait.forLogMessage(".*Server startup complete.*\\n", 1));
                var consul =
                        new GenericContainer<>("hashicorp/consul:2.0.4")
                                .withExposedPorts(8500)
                                .withCommand("agent", "-dev", "-client=0.0.0.0")
                                .waitingFor(Wait.forHttp("/v1/status/leader"));
                var keycloak =
                        new GenericContainer<>("quay.io/keycloak/keycloak:26.7.5")
                                .withExposedPorts(8080)
                                .withCommand("start-dev", "--import-realm")
                                .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
                                .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin-lab")
                                .withCopyFileToContainer(
                                        MountableFile.forHostPath(testRealmPath),
                                        "/opt/keycloak/data/import/workshop-realm.json")
                                .withCopyFileToContainer(
                                        MountableFile.forHostPath(
                                                Path.of("..", "foreign-realm.json")),
                                        "/opt/keycloak/data/import/foreign-realm.json")
                                .waitingFor(
                                        Wait.forHttp(
                                                        "/realms/workshop/.well-known/openid-configuration")
                                                .withStartupTimeout(Duration.ofSeconds(90)))) {
            Startables.deepStart(orderDb, productDb, paymentDb, kafka, rabbit, consul).join();
            if (oidc) {
                keycloak.start();
                keycloakUrl = "http://" + keycloak.getHost() + ":" + keycloak.getMappedPort(8080);
                issuer = keycloakUrl + "/realms/workshop";
            } else {
                issuer = "api-gateway";
            }
            String host;
            try (var socket = new DatagramSocket()) {
                socket.connect(InetAddress.getByName("1.1.1.1"), 53);
                host = socket.getLocalAddress().getHostAddress();
            }
            String consulUrl = "http://" + consul.getHost() + ":" + consul.getMappedPort(8500);
            for (String module :
                    List.of(
                            "order-service",
                            "product-service",
                            "payments-service",
                            "api-gateway")) {
                int port = freePort();
                ports.put(module, port);
                var settings =
                        new ArrayList<>(
                                List.of(
                                        "-Dtraining.auth.enabled=true",
                                        "-Dquarkus.http.port=" + port,
                                        "-Dquarkus.http.host=0.0.0.0",
                                        "-Dservice.registration.enabled=true",
                                        "-Dservice.registration.host=" + host,
                                        "-Dservice.registration.consul-url=" + consulUrl,
                                        "-Dquarkus.rest-client.consul-service-discovery.url="
                                                + consulUrl,
                                        "-Dkafka.bootstrap.servers=" + kafka.getBootstrapServers(),
                                        "-Drabbitmq-host=" + rabbit.getHost(),
                                        "-Drabbitmq-port=" + rabbit.getMappedPort(5672),
                                        "-Dproducts.seed.count=5",
                                        "-Dbank.enabled=false"));
                if (oidc) {
                    settings.add("-Dquarkus.profile=prod,oidc");
                    settings.add("-Dquarkus.oidc.auth-server-url=" + issuer);
                } else {
                    settings.add("-Dmp.jwt.verify.publickey.location=" + publicKey.toUri());
                }
                if (!module.equals("api-gateway")) {
                    var database =
                            switch (module) {
                                case "order-service" -> orderDb;
                                case "product-service" -> productDb;
                                default -> paymentDb;
                            };
                    settings.add(
                            "-Dquarkus.datasource.jdbc.url=jdbc:postgresql://"
                                    + database.getHost()
                                    + ":"
                                    + database.getMappedPort(5432)
                                    + "/workshop");
                }
                launch(module, settings);
            }
            try {
                for (String module : ports.keySet()) {
                    await(base(module) + "/q/health/ready");
                }
                long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
                while (JSON.readTree(
                                        send(
                                                        consulUrl
                                                                + "/v1/health/service/order-service?passing=true",
                                                        null,
                                                        null)
                                                .body())
                                .size()
                        != 1) {
                    assertTrue(System.nanoTime() < deadline);
                    Thread.sleep(100);
                }
                if (oidc) {
                    var discovery =
                            JSON.readTree(
                                    send(issuer + "/.well-known/openid-configuration", null, null)
                                            .body());
                    assertEquals(issuer, discovery.path("issuer").asText());
                    assertEquals(
                            200,
                            send(discovery.path("jwks_uri").asText(), null, null).statusCode());
                }
                String alice = oidc ? user("alice", 42, "USER") : cliToken();
                String bob = user("bob", 43, "USER");
                String viewer = user("viewer", 44, "VIEWER");
                String gateway = base("api-gateway");
                String order = base("order-service");
                String route = gateway + "/gateway/order-service/orders";
                assertStatus(401, send(route, "{\"customerId\":42}", null));
                assertStatus(401, send(order + "/orders", "{\"customerId\":42}", null));
                assertStatus(401, send(route, "{\"customerId\":42}", "not-a-jwt"));
                assertStatus(403, send(route, "{\"customerId\":44}", viewer));
                assertStatus(403, send(route, "{\"customerId\":43}", alice));
                var created = send(route, "{\"customerId\":42}", alice);
                assertStatus(200, created);
                long id = JSON.readTree(created.body()).asLong();
                assertStatus(200, send(route + "/" + id, null, alice));
                assertStatus(403, send(route + "/" + id, null, bob));
                assertStatus(
                        403,
                        send(
                                order + "/orders/" + id + "/apply-discount",
                                "{\"discountPercentage\":10}",
                                bob));
                assertStatus(
                        200,
                        send(
                                route + "/" + id + "/items",
                                "{\"productId\":1,\"quantity\":{\"value\":1},\"price\":{\"value\":\"9007199254740993\",\"currency\":\"PLN\"}}",
                                alice));
                assertStatus(200, send(order + "/orders/" + id, null, alice));
                assertStatus(403, send(gateway + "/order-details/42", null, bob));
                var composition = send(gateway + "/order-details/42", null, alice);
                assertStatus(200, composition);
                assertFalse(
                        JSON.readTree(composition.body()).path("partial").asBoolean(),
                        composition.body());
                assertEquals(
                        "9007199254740993",
                        JSON.readTree(composition.body())
                                .path("orders")
                                .get(0)
                                .path("items")
                                .get(0)
                                .path("price")
                                .path("value")
                                .asText());
                assertStatus(403, send(route + "/" + id + "/process", "", bob));
                var sagaStarted = send(route + "/" + id + "/process", "", alice);
                assertStatus(202, sagaStarted);
                String sagaId = JSON.readTree(sagaStarted.body()).path("sagaId").asText();
                assertStatus(200, send(order + "/order-processes/" + sagaId, null, alice));
                assertStatus(403, send(order + "/order-processes/" + sagaId, null, bob));
                assertStatus(
                        401,
                        send(
                                base("product-service") + "/saga/results/" + UUID.randomUUID(),
                                null,
                                null));
                assertStatus(403, send(base("product-service") + "/saga/commands", "{}", alice));
                assertStatus(403, send(base("payments-service") + "/saga/commands", "{}", alice));
                assertStatus(401, send(order + "/v2/orders", "{\"customerId\":42}", null));
                assertStatus(403, send(order + "/v2/orders", "{\"customerId\":43}", alice));
                var eventOrder = send(order + "/v2/orders", "{\"customerId\":42}", alice);
                assertStatus(201, eventOrder);
                long eventOrderId = JSON.readTree(eventOrder.body()).path("orderId").asLong();
                assertStatus(200, send(order + "/v2/orders/" + eventOrderId, null, alice));
                assertStatus(403, send(order + "/v2/orders/" + eventOrderId, null, bob));
                assertStatus(
                        403, send(order + "/v2/orders/" + eventOrderId + "/snapshot", "", bob));
                assertStatus(
                        204, send(order + "/v2/orders/" + eventOrderId + "/snapshot", "", alice));
                for (String module : ports.keySet()) {
                    assertStatus(401, send(base(module) + "/auth/me", null, null));
                    assertStatus(200, send(base(module) + "/auth/me", null, alice));
                }
                var proxiedIdentity =
                        send(gateway + "/gateway/product-service/auth/me", null, alice);
                assertStatus(200, proxiedIdentity);
                assertEquals(42, JSON.readTree(proxiedIdentity.body()).path("customerId").asLong());
                assertStatus(403, send(gateway + "/reports/snapshot", "", alice));
                if (!oidc) {
                    assertStatus(
                            202,
                            send(order + "/order-views/rebuild", "", user("admin", 42, "ADMIN")));
                    assertStatus(
                            401,
                            send(
                                    route,
                                    "{\"customerId\":42}",
                                    signed(
                                            generator.generateKeyPair(),
                                            42L,
                                            "USER",
                                            issuer,
                                            "training-api",
                                            Instant.now().plusSeconds(60))));
                    assertStatus(
                            401,
                            send(
                                    route,
                                    "{\"customerId\":42}",
                                    signed(
                                            key,
                                            42L,
                                            "USER",
                                            "other-issuer",
                                            "training-api",
                                            Instant.now().plusSeconds(60))));
                    assertStatus(
                            401,
                            send(
                                    route,
                                    "{\"customerId\":42}",
                                    signed(
                                            key,
                                            42L,
                                            "USER",
                                            issuer,
                                            "other-api",
                                            Instant.now().plusSeconds(60))));
                    assertStatus(
                            401,
                            send(
                                    route,
                                    "{\"customerId\":42}",
                                    signed(
                                            key,
                                            42L,
                                            "USER",
                                            issuer,
                                            "training-api",
                                            Instant.now().minusSeconds(5))));
                    assertStatus(
                            403,
                            send(
                                    route,
                                    "{\"customerId\":42}",
                                    signed(
                                            key,
                                            null,
                                            "USER",
                                            issuer,
                                            "training-api",
                                            Instant.now().plusSeconds(60))));
                } else {
                    var smoke =
                            new ProcessBuilder(
                                            Path.of(System.getProperty("java.home"), "bin", "java")
                                                    .toString(),
                                            "-Doidc.base-url=" + keycloakUrl,
                                            "-Dapi.base-url=" + order,
                                            Path.of("..", "OidcLabClient.java")
                                                    .toAbsolutePath()
                                                    .toString(),
                                            "smoke")
                                    .redirectErrorStream(true)
                                    .redirectOutput(
                                            Path.of("target", "auth", "oidc-lab-client.log")
                                                    .toFile())
                                    .start();
                    assertTrue(smoke.waitFor(20, TimeUnit.SECONDS));
                    assertEquals(
                            0,
                            smoke.exitValue(),
                            Files.readString(Path.of("target", "auth", "oidc-lab-client.log")));
                    assertStatus(
                            401,
                            send(
                                    order + "/auth/me",
                                    null,
                                    oidcToken("foreign", "training-cli", "alice", "alice-lab")));
                    assertStatus(
                            401,
                            send(
                                    order + "/auth/me",
                                    null,
                                    oidcToken(
                                            "workshop",
                                            "wrong-audience-cli",
                                            "alice",
                                            "alice-lab")));
                    String[] parts = alice.split("\\.");
                    byte[] signature = Base64.getUrlDecoder().decode(parts[2]);
                    signature[0] ^= 1;
                    assertStatus(
                            401,
                            send(
                                    order + "/auth/me",
                                    null,
                                    parts[0]
                                            + "."
                                            + parts[1]
                                            + "."
                                            + Base64.getUrlEncoder()
                                                    .withoutPadding()
                                                    .encodeToString(signature)));
                    String expiring = oidcToken("workshop", "training-cli", "alice", "alice-lab");
                    long expiration =
                            JSON.readTree(Base64.getUrlDecoder().decode(expiring.split("\\.")[1]))
                                    .path("exp")
                                    .asLong();
                    while (Instant.now().getEpochSecond() <= expiration) {
                        Thread.sleep(200);
                    }
                    assertStatus(401, send(order + "/auth/me", null, expiring));
                }
                Files.writeString(
                        Path.of("target", "auth", oidc ? "oidc-matrix.txt" : "jwt-matrix.txt"),
                        "PASS: 4 actual services; gateway proxy/composition; roles/owners; missing,"
                            + " invalid, expired, wrong issuer/audience/signature; no private key"
                            + " in app\n");
            } finally {
                for (var process : processes) {
                    process.destroy();
                    if (!process.waitFor(5, TimeUnit.SECONDS)) {
                        process.destroyForcibly();
                    }
                }
            }
        }
    }

    private String cliToken() throws Exception {
        Path privateKey = Path.of("target", "auth", "ephemeral-private.pem").toAbsolutePath();
        Files.writeString(
                privateKey,
                "-----BEGIN PRIVATE KEY-----\n"
                        + Base64.getMimeEncoder(64, new byte[] {'\n'})
                                .encodeToString(key.getPrivate().getEncoded())
                        + "\n-----END PRIVATE KEY-----\n");
        Files.setPosixFilePermissions(privateKey, PosixFilePermissions.fromString("rw-------"));
        try {
            var process =
                    new ProcessBuilder(
                                    Path.of(System.getProperty("java.home"), "bin", "java")
                                            .toString(),
                                    Path.of("..", "fixtures", "JwtToken.java")
                                            .toAbsolutePath()
                                            .toString(),
                                    privateKey.toString(),
                                    "42",
                                    "USER")
                            .start();
            try {
                assertTrue(process.waitFor(15, TimeUnit.SECONDS));
                assertEquals(0, process.exitValue());
                return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                        .trim();
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly();
                }
            }
        } finally {
            Files.deleteIfExists(privateKey);
        }
    }

    private String user(String name, long customer, String role) throws Exception {
        return oidc
                ? oidcToken("workshop", "training-cli", name, name + "-lab")
                : signed(
                        key,
                        customer,
                        role,
                        issuer,
                        "training-api",
                        Instant.now().plusSeconds(120));
    }

    private String oidcToken(String realm, String client, String username, String password)
            throws Exception {
        String body =
                "grant_type=password&client_id="
                        + client
                        + "&username="
                        + username
                        + "&password="
                        + URLEncoder.encode(password, StandardCharsets.UTF_8);
        var request =
                HttpRequest.newBuilder(
                                URI.create(
                                        keycloakUrl
                                                + "/realms/"
                                                + realm
                                                + "/protocol/openid-connect/token"))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build();
        var result = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, result.statusCode());
        return JSON.readTree(result.body()).path("access_token").asText();
    }

    private static String signed(
            KeyPair key,
            Long customer,
            String role,
            String issuer,
            String audience,
            Instant expires)
            throws Exception {
        var claims = new LinkedHashMap<String, Object>();
        claims.put("sub", "customer-" + customer);
        claims.put("upn", "customer-" + customer);
        claims.put("iss", issuer);
        claims.put("aud", List.of(audience));
        claims.put("iat", Instant.now().minusSeconds(10).getEpochSecond());
        claims.put("exp", expires.getEpochSecond());
        claims.put("groups", List.of(role));
        if (customer != null) {
            claims.put("customer_id", customer);
        }
        var encoder = Base64.getUrlEncoder().withoutPadding();
        String content =
                encoder.encodeToString(
                                "{\"alg\":\"RS256\",\"typ\":\"JWT\"}"
                                        .getBytes(StandardCharsets.UTF_8))
                        + "."
                        + encoder.encodeToString(JSON.writeValueAsBytes(claims));
        var signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(key.getPrivate());
        signer.update(content.getBytes(StandardCharsets.US_ASCII));
        return content + "." + encoder.encodeToString(signer.sign());
    }

    private static GenericContainer<?> db() {
        return new GenericContainer<>("postgres:18.6")
                .withExposedPorts(5432)
                .withEnv("POSTGRES_DB", "workshop")
                .withEnv("POSTGRES_USER", "quarkus")
                .withEnv("POSTGRES_PASSWORD", "quarkus");
    }

    private static int freePort() throws Exception {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private String base(String module) {
        return "http://127.0.0.1:" + ports.get(module);
    }

    private void launch(String module, List<String> settings) throws Exception {
        var command =
                new ArrayList<>(
                        List.of(
                                Path.of(System.getProperty("java.home"), "bin", "java")
                                        .toString()));
        command.addAll(settings);
        command.add("-Dquarkus.otel.sdk.disabled=true");
        command.add("-jar");
        command.add(
                Path.of(
                                "..",
                                module,
                                "target",
                                System.getProperty("training.auth.jar-folder", "quarkus-app"),
                                "quarkus-run.jar")
                        .toAbsolutePath()
                        .toString());
        processes.add(
                new ProcessBuilder(command)
                        .redirectErrorStream(true)
                        .redirectOutput(
                                Path.of(
                                                "target",
                                                "auth",
                                                module + "-" + (oidc ? "oidc" : "jwt") + ".log")
                                        .toFile())
                        .start());
    }

    private void await(String url) throws Exception {
        long limit = System.nanoTime() + Duration.ofSeconds(50).toNanos();
        while (System.nanoTime() < limit) {
            assertTrue(processes.stream().allMatch(Process::isAlive), "Inspect target/auth logs");
            try {
                if (send(url, null, null).statusCode() == 200) {
                    return;
                }
            } catch (java.io.IOException ignored) {
            }
            Thread.sleep(100);
        }
        fail("Not ready: " + url);
    }

    private static HttpResponse<String> send(String url, String body, String token)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (body == null) {
            request.GET();
        } else {
            request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void assertStatus(int expected, HttpResponse<String> response) {
        assertEquals(expected, response.statusCode(), response.body());
    }
}
