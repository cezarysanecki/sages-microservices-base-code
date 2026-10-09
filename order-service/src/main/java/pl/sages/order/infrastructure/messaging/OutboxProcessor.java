package pl.sages.order.infrastructure.messaging;

import io.quarkus.scheduler.Scheduled;
import io.smallrye.reactive.messaging.MutinyEmitter;
import io.smallrye.reactive.messaging.kafka.KafkaRecord;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import pl.sages.order.infrastructure.persistence.OutboxMessage;

@ApplicationScoped
@Slf4j
public class OutboxProcessor {
    private final EntityManager em;
    private final MutinyEmitter<String> created;
    private final MutinyEmitter<String> placed;

    @Inject
    public OutboxProcessor(
            EntityManager em,
            @Channel("orders-out") MutinyEmitter<String> created,
            @Channel("orders-placed-out") MutinyEmitter<String> placed) {
        this.em = em;
        this.created = created;
        this.placed = placed;
    }

    @Scheduled(
            every = "${outbox.interval:1s}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @Transactional
    public void process() {
        @SuppressWarnings("unchecked")
        List<OutboxMessage> messages =
                em.createNativeQuery(
                                """
                                select * from outbox_message where status='PENDING' and next_attempt_at <= now()
                                order by created_at limit 10 for update skip locked
                                """,
                                OutboxMessage.class)
                        .getResultList();
        for (var message : messages) {
            try {
                var emitter =
                        switch (message.topic) {
                            case "orders" -> created;
                            case "orders-placed" -> placed;
                            default -> throw new IllegalArgumentException("Unknown topic");
                        };
                emitter.sendMessage(
                                KafkaRecord.of(Long.toString(message.aggregateId), message.payload))
                        .await()
                        .atMost(Duration.ofSeconds(2));
                message.status = "PROCESSED";
                log.info(
                        "Outbox confirmed messageId={} topic={}", message.messageId, message.topic);
            } catch (RuntimeException failure) {
                message.attempts++;
                message.nextAttemptAt = Instant.now().plusSeconds(Math.min(10, message.attempts));
                log.warn(
                        "Outbox retry messageId={} attempt={} reason={}",
                        message.messageId,
                        message.attempts,
                        failure.getClass().getSimpleName());
            }
        }
    }
}
