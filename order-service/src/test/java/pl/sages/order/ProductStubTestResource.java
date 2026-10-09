package pl.sages.order;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public class ProductStubTestResource implements QuarkusTestResourceLifecycleManager {
    private Process server;

    @Override
    public Map<String, String> start() {
        try {
            server =
                    new ProcessBuilder(
                                    Path.of(System.getProperty("java.home"), "bin", "java")
                                            .toString(),
                                    Path.of("..", "fixtures", "ProductStub.java").toString(),
                                    "0")
                            .redirectError(ProcessBuilder.Redirect.INHERIT)
                            .start();
            var reader = new BufferedReader(new InputStreamReader(server.getInputStream()));
            String url = reader.readLine();
            if (url == null || !url.startsWith("http://127.0.0.1:")) {
                throw new IllegalStateException("Product stub did not start");
            }
            return Map.of("quarkus.rest-client.product-api.url", url, "product-stub.url", url);
        } catch (Exception failure) {
            stop();
            throw new IllegalStateException("Cannot start Product stub", failure);
        }
    }

    @Override
    public void stop() {
        if (server == null) return;
        server.destroy();
        try {
            if (!server.waitFor(2, TimeUnit.SECONDS)) server.destroyForcibly();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            server.destroyForcibly();
        }
    }
}
