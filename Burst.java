import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

public class Burst {
    public static void main(String[] args) throws Exception {
        if (args.length < 3 || args.length > 6) {
            throw new IllegalArgumentException(
                    "Usage: java Burst.java <local|shared> <A|B> <expected-ok> [requests=10]"
                            + " [workers=1] [ports=8082,8086]");
        }
        String mode = args[0];
        String clientId = args[1];
        int expected = Integer.parseInt(args[2]);
        int requests = args.length > 3 ? Integer.parseInt(args[3]) : 10;
        int workers = args.length > 4 ? Integer.parseInt(args[4]) : 1;
        String[] ports = (args.length > 5 ? args[5] : "8082,8086").split(",");
        if (!List.of("local", "shared").contains(mode)
                || !List.of("A", "B").contains(clientId)
                || requests < 1
                || workers < 1
                || expected < 0
                || expected > requests) {
            throw new IllegalArgumentException("Invalid burst parameters");
        }
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
                var executor = Executors.newFixedThreadPool(workers)) {
            var tasks = new ArrayList<Callable<Result>>();
            for (int i = 0; i < requests; i++) {
                String port = ports[i % ports.length];
                tasks.add(
                        () -> {
                            var request =
                                    HttpRequest.newBuilder(
                                                    URI.create(
                                                            "http://127.0.0.1:"
                                                                    + port
                                                                    + "/limits/"
                                                                    + mode))
                                            .timeout(Duration.ofSeconds(5))
                                            .header("X-Lab-Client", clientId)
                                            .GET()
                                            .build();
                            var response =
                                    http.send(request, HttpResponse.BodyHandlers.discarding());
                            int status = response.statusCode();
                            String instance =
                                    response.headers().firstValue("X-Instance").orElseThrow();
                            if (instance.isBlank() || (status != 200 && status != 429)) {
                                throw new IllegalStateException("Unexpected response: " + status);
                            }
                            if (status == 429) {
                                String retry =
                                        response.headers().firstValue("Retry-After").orElseThrow();
                                if (!retry.matches("[0-9]+") || Long.parseLong(retry) < 1) {
                                    throw new IllegalStateException("Invalid Retry-After");
                                }
                            }
                            return new Result(status, instance);
                        });
            }
            int ok = 0;
            var instances = new HashSet<String>();
            var counts = new TreeMap<String, Integer>();
            for (var future : executor.invokeAll(tasks)) {
                Result result = future.get(); // błąd transportu lub walidacji kończy test
                if (result.status() == 200) {
                    ok++;
                }
                instances.add(result.instance());
                counts.merge(result.instance() + " HTTP " + result.status(), 1, Integer::sum);
            }
            counts.forEach((key, count) -> System.out.println(key + ": " + count));
            if (ok != expected || instances.size() != Math.min(requests, ports.length)) {
                throw new IllegalStateException(
                        "Expected "
                                + expected
                                + " successes and all requested replicas; got "
                                + ok);
            }
            System.out.println("PASS: counts, replicas and Retry-After");
        }
    }

    private record Result(int status, String instance) {}
}
