package pl.sages.order.infrastructure.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import pl.sages.order.domain.order.OrderCreatedEvent;
import pl.sages.order.domain.order.OrderCreatedPublisher;
import pl.sages.order.domain.order.OrderPlacedEvent;
import pl.sages.order.domain.order.OrderPlacedRecorder;
import pl.sages.order.infrastructure.persistence.OutboxMessage;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class OutboxOrderEvents implements OrderCreatedPublisher, OrderPlacedRecorder {
    private final ObjectMapper json;
    private final EntityManager em;

    @Transactional(Transactional.TxType.MANDATORY)
    public void publish(OrderCreatedEvent event) {
        save(event.eventId(), event.orderId(), "orders", event);
    }

    @Transactional(Transactional.TxType.MANDATORY)
    public void record(OrderPlacedEvent event) {
        save(event.messageId(), event.orderId(), "orders-placed", event);
    }

    private void save(java.util.UUID id, long aggregate, String topic, Object event) {
        try {
            em.persist(new OutboxMessage(id, aggregate, topic, json.writeValueAsString(event)));
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot persist outbox", failure);
        }
    }
}
