package pl.sages.order;

import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.sages.order.domain.order.OrderCommandHandler;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;
import pl.sages.order.domain.order.command.AddOrderItemCommand;
import pl.sages.order.domain.order.command.CreateOrderCommand;
import pl.sages.order.infrastructure.saga.SagaProtocol.Reply;
import pl.sages.order.infrastructure.saga.SagaStore;

@QuarkusTest
class SagaStoreTest {
    @Inject SagaStore sagas;
    @Inject OrderCommandHandler commands;
    @Inject EntityManager em;

    @Test
    void rolledBackInboxIsReplayableAndDuplicateOrLateResultsDoNotRepeatTransitions() {
        var order = commands.handle(new CreateOrderCommand(42L));
        commands.handle(new AddOrderItemCommand(order, 1L, new Quantity(2), new Price(50, "PLN")));
        UUID id = sagas.start(order.id());
        var reserved =
                new Reply(UUID.randomUUID(), id, commandId(id, "reserve"), "reserve", true, null);
        assertThrows(
                IllegalStateException.class,
                () ->
                        QuarkusTransaction.requiringNew()
                                .run(
                                        () -> {
                                            sagas.apply(reserved);
                                            throw new IllegalStateException(
                                                    "Controlled local rollback");
                                        }));
        assertEquals("RESERVING_INVENTORY", sagas.status(id).state());
        assertEquals(
                0,
                count(
                        "SELECT count(*) FROM saga_inbox WHERE message_id='"
                                + reserved.messageId()
                                + "'"));
        sagas.apply(reserved);
        sagas.apply(reserved);
        var once = sagas.status(id);
        assertEquals("CHARGING_PAYMENT", once.state());
        assertEquals(
                2, count("SELECT count(*) FROM saga_command_outbox WHERE saga_id='" + id + "'"));
        sagas.apply(new Reply(UUID.randomUUID(), id, reserved.commandId(), "reserve", true, null));
        assertEquals(once.history(), sagas.status(id).history());
        sagas.apply(
                new Reply(
                        UUID.randomUUID(),
                        id,
                        commandId(id, "charge"),
                        "charge",
                        false,
                        "PAYMENT_DECLINED"));
        assertEquals("RELEASING_INVENTORY", sagas.status(id).state());
        sagas.apply(
                new Reply(UUID.randomUUID(), id, commandId(id, "release"), "release", true, null));
        assertEquals("COMPENSATED", sagas.status(id).state());
        assertEquals(
                0,
                count(
                        "SELECT count(*) FROM saga_command_outbox WHERE saga_id='"
                                + id
                                + "' AND action='refund'"));
    }

    private long count(String sql) {
        return QuarkusTransaction.requiringNew()
                .call(() -> ((Number) em.createNativeQuery(sql).getSingleResult()).longValue());
    }

    private static UUID commandId(UUID id, String action) {
        return UUID.nameUUIDFromBytes((id + ":" + action).getBytes(StandardCharsets.UTF_8));
    }
}
