package pl.sages.order.support;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.time.Duration;
import java.util.Map;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

public class BrokerTestResource implements QuarkusTestResourceLifecycleManager {
    public static GenericContainer<?> rabbit;

    public Map<String, String> start() {
        rabbit =
                new GenericContainer<>("rabbitmq:4.3.6-management")
                        .withExposedPorts(5672, 15672)
                        .waitingFor(Wait.forLogMessage(".*Server startup complete.*\\n", 1))
                        .withStartupTimeout(Duration.ofSeconds(120));
        rabbit.start();
        try {
            var result =
                    rabbit.execInContainer(
                            "rabbitmqctl",
                            "set_policy",
                            "order-retry-limit",
                            "^order-item-added$",
                            "{\"delivery-limit\":3}",
                            "--priority",
                            "100",
                            "--apply-to",
                            "quorum_queues");
            if (result.getExitCode() != 0) {
                throw new IllegalStateException(result.getStderr());
            }
        } catch (Exception failure) {
            rabbit.stop();
            throw new IllegalStateException(failure);
        }
        return Map.of(
                "rabbitmq-host",
                rabbit.getHost(),
                "rabbitmq-port",
                rabbit.getMappedPort(5672).toString(),
                "test.rabbit.container-id",
                rabbit.getContainerId());
    }

    public void stop() {
        if (rabbit != null) {
            rabbit.stop();
        }
    }
}
