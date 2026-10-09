package pl.sages.order.infrastructure.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.reactive.messaging.MutinyEmitter;
import io.smallrye.reactive.messaging.kafka.KafkaRecord;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import org.eclipse.microprofile.reactive.messaging.Channel;
import pl.sages.order.domain.order.OrderCreatedEvent;
import pl.sages.order.domain.order.OrderCreatedPublisher;

@ApplicationScoped
public class KafkaOrderCreatedPublisher implements OrderCreatedPublisher {
    private final ObjectMapper json;
    private final MutinyEmitter<String> emitter;

    @Inject
    public KafkaOrderCreatedPublisher(
            ObjectMapper json, @Channel("orders-out") MutinyEmitter<String> emitter) {
        this.json = json;
        this.emitter = emitter;
    }

    public void publish(OrderCreatedEvent event) {
        try {
            emitter.sendMessage(
                            KafkaRecord.of(
                                    event.orderId().toString(), json.writeValueAsString(event)))
                    .await()
                    .atMost(Duration.ofSeconds(5));
        } catch (Exception failure) {
            throw new IllegalStateException("Kafka publication failed", failure);
        }
    }
}
