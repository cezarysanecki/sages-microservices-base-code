package pl.sages.order;

import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import pl.sages.order.domain.order.OrderId;
import pl.sages.order.domain.order.OrderService;

@QuarkusTest
class OutboxTransactionTest {
    @Inject OrderService orders;
    @Inject EntityManager em;

    @Test
    void rollbackRemovesBothOrderAndOutboxRecord() {
        var id = new AtomicReference<OrderId>();
        assertThrows(
                IllegalStateException.class,
                () ->
                        QuarkusTransaction.requiringNew()
                                .run(
                                        () -> {
                                            id.set(orders.createOrder(100L));
                                            throw new IllegalStateException("Controlled rollback");
                                        }));
        assertNotNull(id.get());
        assertEquals(
                0L,
                ((Number)
                                em.createNativeQuery("select count(*) from orders where id=:id")
                                        .setParameter("id", id.get().id())
                                        .getSingleResult())
                        .longValue());
        assertEquals(
                0L,
                ((Number)
                                em.createNativeQuery(
                                                "select count(*) from outbox_message where"
                                                        + " aggregate_id=:id")
                                        .setParameter("id", id.get().id())
                                        .getSingleResult())
                        .longValue());
    }
}
