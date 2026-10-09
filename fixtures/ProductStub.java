import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.concurrent.Executors;

/** Deterministic Product supplier for retry, timeout and circuit-breaker experiments. */
public class ProductStub {
    private static final Object JOURNAL_LOCK = new Object();
    private static final ArrayDeque<String> REQUESTS = new ArrayDeque<>();
    private static volatile int healthyDelay;

    public static void main(String[] args) throws Exception {
        int port = args.length == 0 ? 9091 : Integer.parseInt(args[0]);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", ProductStub::handle);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
        server.start();
        System.out.println("http://127.0.0.1:" + server.getAddress().getPort());
        System.out.flush();
    }

    private static void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/__admin/reset") || path.equals("/__admin/requests/reset")) {
                if (!exchange.getRequestMethod().equals("POST")) {
                    reply(exchange, 405, "{}");
                    return;
                }
                synchronized (JOURNAL_LOCK) {
                    REQUESTS.clear();
                }
                if (path.equals("/__admin/reset")) {
                    healthyDelay = 0;
                }
                reply(exchange, 200, "{}");
                return;
            }
            if (path.equals("/__admin/requests")) {
                String journal;
                synchronized (JOURNAL_LOCK) {
                    journal = String.join(",", REQUESTS);
                }
                reply(exchange, 200, "{\"requests\":[" + journal + "]}");
                return;
            }
            if (path.equals("/__admin/delay") && exchange.getRequestMethod().equals("POST")) {
                String query = exchange.getRequestURI().getQuery();
                int delay = Integer.parseInt(query == null ? "0" : query.replace("ms=", ""));
                if (delay < 0 || delay > 2000) {
                    throw new IllegalArgumentException();
                }
                healthyDelay = delay;
                reply(exchange, 200, "{}");
                return;
            }
            if (!exchange.getRequestMethod().equals("GET")
                    || !path.matches("/v1/products/[0-9]+")) {
                reply(exchange, 404, "{}");
                return;
            }
            long id = Long.parseLong(path.substring(path.lastIndexOf('/') + 1));
            synchronized (JOURNAL_LOCK) {
                if (REQUESTS.size() == 10000) {
                    REQUESTS.removeFirst();
                }
                REQUESTS.addLast("{\"method\":\"GET\",\"productId\":" + id + "}");
            }
            if (id == 1999) {
                return;
            } // close without headers: simulated lost connection
            if (id == 1997) {
                reply(exchange, 503, "{\"message\":\"supplier unavailable\"}");
                return;
            }
            if (id != 1001 && id != 1998) {
                reply(exchange, 404, "{}");
                return;
            }
            Thread.sleep(id == 1998 ? 1500 : healthyDelay);
            reply(
                    exchange,
                    200,
                    "{\"id\":"
                            + id
                            + ",\"name\":\"probe\",\"price\":\"100\",\"currency\":\"PLN\"}");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
        } catch (IllegalArgumentException failure) {
            // Malformed administrative input closes this laboratory connection.
        }
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
