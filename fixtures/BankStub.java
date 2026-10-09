import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class BankStub {
    private static final ConcurrentHashMap<UUID, Authorization> authorizations =
            new ConcurrentHashMap<>();

    private static final class Authorization {
        final String payload;
        final UUID id = UUID.randomUUID();
        final AtomicInteger calls = new AtomicInteger(1);

        Authorization(String payload) {
            this.payload = payload;
        }
    }

    public static void main(String[] args) throws Exception {
        int port = args.length == 0 ? 8083 : Integer.parseInt(args[0]);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext(
                "/effects",
                exchange -> reply(exchange, 200, "{\"effects\":" + authorizations.size() + "}"));
        server.createContext(
                "/authorizations",
                exchange -> {
                    try {
                        if (exchange.getRequestMethod().equals("GET")) {
                            UUID key =
                                    UUID.fromString(
                                            exchange.getRequestURI()
                                                    .getPath()
                                                    .substring("/authorizations/".length()));
                            var saved = authorizations.get(key);
                            if (saved == null) {
                                reply(exchange, 404, "{}");
                                return;
                            }
                            reply(
                                    exchange,
                                    200,
                                    "{\"idempotencyKey\":\""
                                            + key
                                            + "\",\"authorizationId\":\""
                                            + saved.id
                                            + "\",\"calls\":"
                                            + saved.calls.get()
                                            + ",\"effects\":1}");
                            return;
                        }
                        if (!exchange.getRequestMethod().equals("POST")) {
                            reply(exchange, 405, "{}");
                            return;
                        }
                        UUID key =
                                UUID.fromString(
                                        exchange.getRequestHeaders().getFirst("Idempotency-Key"));
                        byte[] bytes = exchange.getRequestBody().readNBytes(65537);
                        if (bytes.length > 65536) {
                            reply(exchange, 413, "{}");
                            return;
                        }
                        String payload = new String(bytes, StandardCharsets.UTF_8);
                        var candidate = new Authorization(payload);
                        var saved = authorizations.putIfAbsent(key, candidate);
                        if (saved == null) {
                            saved = candidate;
                        } else {
                            if (!saved.payload.equals(payload)) {
                                reply(
                                        exchange,
                                        409,
                                        "{\"error\":\"key reused for a different request\"}");
                                return;
                            }
                            saved.calls.incrementAndGet();
                        }
                        reply(exchange, 200, "{\"authorizationId\":\"" + saved.id + "\"}");
                    } catch (IllegalArgumentException | NullPointerException invalid) {
                        reply(exchange, 400, "{}");
                    }
                });
        server.start();
        System.out.println("Bank stub: http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var stream = exchange.getResponseBody()) {
            stream.write(bytes);
        }
        exchange.close();
    }
}
