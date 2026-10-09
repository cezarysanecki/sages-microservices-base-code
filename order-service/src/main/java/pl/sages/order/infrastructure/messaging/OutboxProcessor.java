package pl.sages.order.infrastructure.messaging;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduler;
import io.smallrye.reactive.messaging.MutinyEmitter;
import io.smallrye.reactive.messaging.kafka.KafkaRecord;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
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
    private final Scheduler scheduler;
    private volatile boolean stopping;
    private final MutinyEmitter<String> created;
    private final KafkaPlacedPublisher placed;

    @Inject
    public OutboxProcessor(
            EntityManager em,
            Scheduler scheduler,
            @Channel("orders-out") MutinyEmitter<String> created,
            KafkaPlacedPublisher placed) {
        this.em = em;
        this.scheduler = scheduler;
        this.created = created;
        this.placed = placed;
    }

    void shutdown(@Observes ShutdownEvent event) {
        stopping = true;
        scheduler.pause();
    }

    @Scheduled(
            every = "${outbox.interval:1s}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @Transactional
    public void process() {
        if (stopping) {
            return;
        }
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
                if (message.topic.equals("orders")) {
                    created.sendMessage(
                                    KafkaRecord.of(
                                            Long.toString(message.aggregateId), message.payload))
                            .await()
                            .atMost(Duration.ofSeconds(2));
                } else if (message.topic.equals("orders-placed")) {
                    placed.publish(Long.toString(message.aggregateId), message.payload);
                } else {
                    throw new IllegalArgumentException("Unknown topic");
                }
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
