package pl.sages.payment.infrastructure.messaging;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.concurrent.LinkedBlockingDeque;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
@Slf4j
public class ConsumptionLog {
    private final String instance;
    private final LinkedBlockingDeque<Record> recent = new LinkedBlockingDeque<>(100);

    public ConsumptionLog(@ConfigProperty(name = "payment.instance-id") String instance) {
        this.instance = instance;
    }

    public void record(String messageId, String key, int partition, long offset) {
        var entry = new Record(instance, messageId, key, partition, offset);
        while (!recent.offerLast(entry)) {
            recent.pollFirst();
        }
        log.info(
                "instance={} key={} partition={} offset={} messageId={}",
                instance,
                key,
                partition,
                offset,
                messageId);
    }

    public List<Record> recent() {
        return List.copyOf(recent);
    }

    public record Record(
            String instance, String messageId, String key, int partition, long offset) {}
}
