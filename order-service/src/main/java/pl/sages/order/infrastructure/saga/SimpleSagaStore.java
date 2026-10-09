package pl.sages.order.infrastructure.saga;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import pl.sages.order.domain.order.Order;
import pl.sages.order.domain.order.OrderChangeRecorder;
import pl.sages.order.domain.order.OrderId;
import pl.sages.order.infrastructure.saga.SagaProtocol.Command;
import pl.sages.order.infrastructure.saga.SagaProtocol.Line;

@ApplicationScoped
public class SimpleSagaStore {
    private final EntityManager orders;
    private final ObjectMapper json;
    private final OrderChangeRecorder projections;

    public SimpleSagaStore(
            EntityManager orders, ObjectMapper json, OrderChangeRecorder projections) {
        this.orders = orders;
        this.json = json;
        this.projections = projections;
    }

    @Transactional(rollbackOn = Exception.class)
    public Start begin(long orderId) throws Exception {
        var order = orders.find(Order.class, new OrderId(orderId), LockModeType.PESSIMISTIC_WRITE);
        if (order == null) {
            throw new NotFoundException();
        }
        SimpleSagaRecord previous = SimpleSagaRecord.find("orderId", orderId).firstResult();
        if (previous != null) {
            return new Start(false, json.readValue(previous.commandJson, Command.class));
        }
        order.beginSaga();
        projections.changed(order.getId());
        UUID sagaId = UUID.randomUUID();
        var command =
                new Command(
                        UUID.randomUUID(),
                        sagaId,
                        commandId(sagaId, "reserve"),
                        sagaId.toString(),
                        "reserve",
                        orderId,
                        order.getCustomerId(),
                        Long.toString(order.getTotalPrice()),
                        order.currency(),
                        order.getOrderItems().stream()
                                .map(
                                        item ->
                                                new Line(
                                                        item.getProductId(),
                                                        item.getQuantity().value()))
                                .toList());
        var row = new SimpleSagaRecord();
        row.id = sagaId;
        row.orderId = orderId;
        row.state = "RESERVING";
        row.commandJson = json.writeValueAsString(command);
        row.updatedAt = Instant.now();
        row.persist();
        return new Start(true, command);
    }

    @Transactional
    public void move(Command command, String state, String failure) {
        SimpleSagaRecord row =
                SimpleSagaRecord.findById(command.sagaId(), LockModeType.PESSIMISTIC_WRITE);
        row.state = state;
        row.failureCode = failure;
        row.updatedAt = Instant.now();
        if (state.equals("COMPLETED") || state.equals("COMPENSATED")) {
            var order =
                    orders.find(
                            Order.class, new OrderId(row.orderId), LockModeType.PESSIMISTIC_WRITE);
            if (state.equals("COMPLETED")) {
                order.completeSaga();
            } else {
                order.rejectSaga();
            }
            projections.changed(order.getId());
        }
    }

    @Transactional
    public Status status(long orderId) {
        SimpleSagaRecord row = SimpleSagaRecord.find("orderId", orderId).firstResult();
        if (row == null) {
            throw new NotFoundException();
        }
        return new Status(row.id, row.state, row.failureCode, row.updatedAt);
    }

    static UUID commandId(UUID sagaId, String action) {
        return UUID.nameUUIDFromBytes((sagaId + ":" + action).getBytes(StandardCharsets.UTF_8));
    }

    public record Start(boolean created, Command command) {}

    public record Status(UUID sagaId, String state, String failureCode, Instant updatedAt) {}
}
