package pl.sages.payment.support;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public class BankTestResource implements QuarkusTestResourceLifecycleManager {
    private Process process;

    public Map<String, String> start() {
        try {
            int port;
            try (var socket = new ServerSocket(0)) {
                port = socket.getLocalPort();
            }
            String base = "http://127.0.0.1:" + port;
            Path source = Path.of("..", "fixtures", "BankStub.java").toAbsolutePath().normalize();
            process =
                    new ProcessBuilder(
                                    Path.of(System.getProperty("java.home"), "bin", "java")
                                            .toString(),
                                    source.toString(),
                                    Integer.toString(port))
                            .redirectErrorStream(true)
                            .redirectOutput(Path.of("target", "bank-stub.log").toFile())
                            .start();
            var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (System.nanoTime() < deadline) {
                try {
                    if (client.send(
                                            HttpRequest.newBuilder(URI.create(base + "/effects"))
                                                    .timeout(Duration.ofSeconds(1))
                                                    .build(),
                                            HttpResponse.BodyHandlers.discarding())
                                    .statusCode()
                            == 200) {
                        return Map.of("bank.base-url", base, "bank.enabled", "false");
                    }
                } catch (java.io.IOException unavailable) {
                }
                Thread.sleep(50);
            }
            throw new IllegalStateException("Bank stub did not start");
        } catch (Exception failure) {
            stop();
            throw new IllegalStateException(failure);
        }
    }

    public void stop() {
        if (process != null) {
            process.destroy();
            try {
                if (!process.waitFor(5, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                process.destroyForcibly();
            }
        }
    }
}
