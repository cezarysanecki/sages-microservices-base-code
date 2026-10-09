import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;

public class OidcLabClient {
    private static final Pattern ACCESS_TOKEN =
            Pattern.compile("\"access_token\"\\s*:\\s*\"([A-Za-z0-9._-]+)\"");

    public static void main(String[] args) throws Exception {
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            if (args.length >= 2 && args.length <= 4 && args[0].equals("token")) {
                System.out.println(
                        token(
                                http,
                                args[1],
                                args.length > 2 ? args[2] : "workshop",
                                args.length > 3 ? args[3] : "training-cli"));
            } else if (args.length >= 1
                    && args.length <= 2
                    && args[0].equals("smoke")
                    && (args.length == 1 || args[1].equals("--expiry"))) {
                smoke(http, args.length == 2);
            } else {
                throw new IllegalArgumentException(
                        "Usage: java OidcLabClient.java token <alice|bob|viewer> [realm] [client]"
                                + " OR smoke [--expiry]");
            }
        }
    }

    private static String token(HttpClient http, String user, String realm, String client)
            throws Exception {
        if (!List.of("alice", "bob", "viewer").contains(user)
                || !List.of("workshop", "foreign").contains(realm)
                || !List.of("training-cli", "wrong-audience-cli").contains(client)) {
            throw new IllegalArgumentException("Unknown lab user, realm or client");
        }
        String form =
                "grant_type=password&client_id="
                        + encode(client)
                        + "&username="
                        + encode(user)
                        + "&password="
                        + encode(user + "-lab")
                        + "&scope=openid";
        var request =
                HttpRequest.newBuilder(
                                URI.create(
                                        System.getProperty("oidc.base-url", "http://localhost:8180")
                                                + "/realms/"
                                                + realm
                                                + "/protocol/openid-connect/token"))
                        .timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(form))
                        .build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        var matcher = ACCESS_TOKEN.matcher(response.body());
        if (response.statusCode() != 200 || !matcher.find()) {
            throw new IllegalStateException(
                    "Cannot obtain access token: HTTP " + response.statusCode());
        }
        return matcher.group(1);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static void check(HttpClient http, String path, String bearer, int expected)
            throws Exception {
        var request =
                HttpRequest.newBuilder(
                                URI.create(
                                        System.getProperty("api.base-url", "http://localhost:8080")
                                                + "/oidc-lab/"
                                                + path))
                        .timeout(Duration.ofSeconds(10));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        int status =
                http.send(request.GET().build(), HttpResponse.BodyHandlers.discarding())
                        .statusCode();
        if (status != expected) {
            throw new IllegalStateException(path + ": expected " + expected + ", got " + status);
        }
        System.out.println("PASS " + path + ": " + status);
    }

    private static void smoke(HttpClient http, boolean expiry) throws Exception {
        String alice = token(http, "alice", "workshop", "training-cli");
        String bob = token(http, "bob", "workshop", "training-cli");
        check(http, "me", null, 401);
        check(http, "me", alice, 200);
        check(http, "customers/42", alice, 200);
        check(http, "customers/43", alice, 403);
        check(http, "customers/43", bob, 200);
        check(http, "customers/42", bob, 403);
        check(http, "me", token(http, "viewer", "workshop", "training-cli"), 403);
        check(http, "me", token(http, "alice", "workshop", "wrong-audience-cli"), 401);
        check(http, "me", token(http, "alice", "foreign", "training-cli"), 401);
        String[] parts = alice.split("\\.");
        parts[2] = (parts[2].startsWith("A") ? "B" : "A") + parts[2].substring(1);
        check(http, "me", String.join(".", parts), 401);
        if (expiry) {
            String shortLived = token(http, "alice", "workshop", "training-cli");
            System.out.println("Waiting 62 seconds for token expiry...");
            Thread.sleep(62_000);
            check(http, "me", shortLived, 401);
        }
    }
}
