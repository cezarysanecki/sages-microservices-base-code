package pl.sages.payment.support;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.testcontainers.kafka.KafkaContainer;

public class KafkaTestResource implements QuarkusTestResourceLifecycleManager {
    private KafkaContainer kafka;

    public Map<String, String> start() {
        kafka = new KafkaContainer("apache/kafka:4.3.1");
        kafka.start();
        try (var admin = Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            admin.createTopics(
                            List.of(
                                    new NewTopic("orders", 3, (short) 1),
                                    new NewTopic("orders-placed", 3, (short) 1)))
                    .all()
                    .get();
        } catch (Exception failure) {
            kafka.stop();
            throw new IllegalStateException(failure);
        }
        return Map.of(
                "kafka.bootstrap.servers",
                kafka.getBootstrapServers(),
                "test.kafka.container-id",
                kafka.getContainerId());
    }

    public void stop() {
        if (kafka != null) {
            kafka.stop();
        }
    }
}
