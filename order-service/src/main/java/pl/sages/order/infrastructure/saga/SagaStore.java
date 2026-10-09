package pl.sages.order.infrastructure.saga;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import pl.sages.order.domain.order.Order;
import pl.sages.order.domain.order.OrderChangeRecorder;
import pl.sages.order.domain.order.OrderId;
import pl.sages.order.domain.saga.OrderSaga;
import pl.sages.order.domain.saga.SagaState;
import pl.sages.order.infrastructure.saga.SagaProtocol.Command;
import pl.sages.order.infrastructure.saga.SagaProtocol.Line;
import pl.sages.order.infrastructure.saga.SagaProtocol.Reply;

@ApplicationScoped
public class SagaStore implements PanacheRepositoryBase<OrderSaga, UUID> {
    private final EntityManager em;
    private final ObjectMapper json;
    private final OrderChangeRecorder projections;
    private final int maxAttempts;
    private final long leaseMillis;
    private final boolean rejectCompletion;

    public SagaStore(
            EntityManager em,
            ObjectMapper json,
            OrderChangeRecorder projections,
            @ConfigProperty(name = "training.saga.max-attempts", defaultValue = "5")
                    int maxAttempts,
            @ConfigProperty(name = "training.saga.lease-ms", defaultValue = "10000")
                    long leaseMillis,
            @ConfigProperty(name = "training.saga.reject-completion", defaultValue = "false")
                    boolean rejectCompletion) {
        if (maxAttempts < 1 || leaseMillis < 100) {
            throw new IllegalArgumentException("Invalid recovery budget");
        }
        this.em = em;
        this.json = json;
        this.projections = projections;
        this.maxAttempts = maxAttempts;
        this.leaseMillis = leaseMillis;
        this.rejectCompletion = rejectCompletion;
    }

    @Transactional
    public UUID start(long orderId) {
        var order = em.find(Order.class, new OrderId(orderId), LockModeType.PESSIMISTIC_WRITE);
        if (order == null) {
            throw new NotFoundException();
        }
        OrderSaga existing = find("orderId", orderId).firstResult();
        if (existing != null) {
            return existing.id();
        }
        order.beginSaga();
        projections.changed(order.getId());
        var saga = OrderSaga.start(orderId, order.getCustomerId());
        persist(saga);
        history(saga);
        var lines =
                order.getOrderItems().stream()
                        .map(item -> new Line(item.getProductId(), item.getQuantity().value()))
                        .sorted(Comparator.comparingLong(Line::productId))
                        .toList();
        var command =
                new Command(
                        UUID.randomUUID(),
                        saga.id(),
                        commandId(saga.id(), "reserve"),
                        saga.id().toString(),
                        "reserve",
                        orderId,
                        order.getCustomerId(),
                        Long.toString(order.getTotalPrice()),
                        order.currency(),
                        lines);
        enqueue(command);
        move(saga, SagaState.RESERVING_INVENTORY);
        return saga.id();
    }

    @Transactional
    public Status status(UUID id) {
        var saga = findById(id);
        if (saga == null) {
            throw new NotFoundException();
        }
        List<String> states =
                SagaHistory.<SagaHistory>find("sagaId = ?1 order by sequenceNumber", id)
                        .list()
                        .stream()
                        .map(row -> row.state)
                        .toList();
        return new Status(
                id,
                saga.orderId(),
                saga.customerId(),
                saga.state().name(),
                saga.failureCode(),
                saga.updatedAt(),
                List.copyOf(states));
    }

    @Transactional
    public Work claim() {
        List<SagaCommandOutbox> rows =
                SagaCommandOutbox.<SagaCommandOutbox>find(
                                "status = 'PENDING' and nextAttemptAt <= ?1 and (leaseUntil is null"
                                    + " or leaseUntil <= ?1) and sagaId in (select id from"
                                    + " OrderSaga where state not in ?2) order by nextAttemptAt",
                                Instant.now(),
                                List.of(
                                        SagaState.COMPLETED,
                                        SagaState.COMPENSATED,
                                        SagaState.MANUAL_INTERVENTION))
                        .withLock(LockModeType.PESSIMISTIC_WRITE)
                        .withHint("jakarta.persistence.lock.timeout", -2)
                        .page(0, 1)
                        .list();
        if (rows.isEmpty()) {
            return null;
        }
        var row = rows.getFirst();
        row.attempts++;
        row.leaseUntil = Instant.now().plusMillis(leaseMillis);
        return new Work(decode(row.payload, Command.class), row.attempts > maxAttempts);
    }

    @Transactional
    public void apply(Reply reply) {
        if (reply.messageId() == null
                || reply.sagaId() == null
                || reply.commandId() == null
                || reply.action() == null) {
            throw new IllegalArgumentException("Incomplete participant reply");
        }
        var saga = findById(reply.sagaId(), LockModeType.PESSIMISTIC_WRITE);
        if (saga == null) {
            throw new IllegalArgumentException("Unknown saga reply");
        }
        SagaCommandOutbox command =
                SagaCommandOutbox.findById(reply.commandId(), LockModeType.PESSIMISTIC_WRITE);
        if (command == null
                || !command.sagaId.equals(reply.sagaId())
                || !command.action.equals(reply.action())) {
            throw new IllegalArgumentException("Reply does not match a command");
        }
        if (SagaInbox.findById(reply.messageId()) != null
                || saga.state().terminal()
                || command.status.equals("CONFIRMED")) {
            return;
        }
        var receipt = new SagaInbox();
        receipt.messageId = reply.messageId();
        receipt.receivedAt = Instant.now();
        receipt.persist();
        String expected =
                switch (saga.state()) {
                    case RESERVING_INVENTORY -> "reserve";
                    case CHARGING_PAYMENT -> "charge";
                    case REFUNDING_PAYMENT -> "refund";
                    case RELEASING_INVENTORY -> "release";
                    default -> "none";
                };
        if (!expected.equals(reply.action())) {
            return;
        } // late results never move the state backward
        command.status = "CONFIRMED";
        command.leaseUntil = null;
        var original = decode(command.payload, Command.class);
        var order =
                em.find(Order.class, new OrderId(saga.orderId()), LockModeType.PESSIMISTIC_WRITE);
        switch (reply.action()) {
            case "reserve" -> {
                if (reply.accepted()) {
                    move(saga, SagaState.INVENTORY_RESERVED);
                    enqueue(next(original, "charge", reply.messageId()));
                    move(saga, SagaState.CHARGING_PAYMENT);
                } else {
                    saga.fail(reply.failureCode());
                    order.rejectSaga();
                    projections.changed(order.getId());
                    move(saga, SagaState.COMPENSATED);
                }
            }
            case "charge" -> {
                if (reply.accepted()) {
                    move(saga, SagaState.PAYMENT_CHARGED);
                    if (rejectCompletion) {
                        saga.fail("ORDER_COMPLETION_REJECTED");
                        enqueue(next(original, "refund", reply.messageId()));
                        move(saga, SagaState.REFUNDING_PAYMENT);
                    } else {
                        order.completeSaga();
                        projections.changed(order.getId());
                        move(saga, SagaState.COMPLETED);
                    }
                } else {
                    saga.fail(reply.failureCode());
                    enqueue(next(original, "release", reply.messageId()));
                    move(saga, SagaState.RELEASING_INVENTORY);
                }
            }
            case "refund" -> {
                if (reply.accepted()) {
                    enqueue(next(original, "release", reply.messageId()));
                    move(saga, SagaState.RELEASING_INVENTORY);
                } else {
                    saga.fail("REFUND_REJECTED");
                    move(saga, SagaState.MANUAL_INTERVENTION);
                }
            }
            case "release" -> {
                if (reply.accepted()) {
                    order.rejectSaga();
                    projections.changed(order.getId());
                    move(saga, SagaState.COMPENSATED);
                } else {
                    saga.fail("RELEASE_REJECTED");
                    move(saga, SagaState.MANUAL_INTERVENTION);
                }
            }
            default -> throw new IllegalArgumentException("Unknown action");
        }
    }

    @Transactional
    public void retry(Command command, String failure) {
        var saga = findById(command.sagaId(), LockModeType.PESSIMISTIC_WRITE);
        SagaCommandOutbox row =
                SagaCommandOutbox.findById(command.commandId(), LockModeType.PESSIMISTIC_WRITE);
        if (saga.state().terminal() || !row.status.equals("PENDING")) {
            return;
        }
        row.leaseUntil = null;
        row.nextAttemptAt = Instant.now().plusSeconds(1);
        if (row.attempts >= maxAttempts) {
            row.status = "EXHAUSTED";
            saga.fail(command.action().toUpperCase() + "_" + failure);
            move(saga, SagaState.MANUAL_INTERVENTION);
        }
    }

    @Transactional
    public void stopForManual(Command command, String code) {
        var saga = findById(command.sagaId(), LockModeType.PESSIMISTIC_WRITE);
        SagaCommandOutbox row =
                SagaCommandOutbox.findById(command.commandId(), LockModeType.PESSIMISTIC_WRITE);
        if (saga.state().terminal() || !row.status.equals("PENDING")) {
            return;
        }
        row.status = "EXHAUSTED";
        row.leaseUntil = null;
        saga.fail(command.action().toUpperCase() + "_" + code);
        move(saga, SagaState.MANUAL_INTERVENTION);
    }

    private void enqueue(Command command) {
        var row = new SagaCommandOutbox();
        row.commandId = command.commandId();
        row.sagaId = command.sagaId();
        row.action = command.action();
        row.payload = encode(command);
        row.status = "PENDING";
        row.nextAttemptAt = Instant.now();
        row.persist();
    }

    private void move(OrderSaga saga, SagaState next) {
        saga.moveTo(next);
        history(saga);
    }

    private void history(OrderSaga saga) {
        var row = new SagaHistory();
        row.id = UUID.randomUUID();
        row.sagaId = saga.id();
        row.sequenceNumber = Math.toIntExact(SagaHistory.count("sagaId", saga.id())) + 1;
        row.state = saga.state().name();
        row.changedAt = Instant.now();
        row.persist();
        em.flush();
    }

    private static Command next(Command old, String action, UUID cause) {
        return new Command(
                UUID.randomUUID(),
                old.sagaId(),
                commandId(old.sagaId(), action),
                cause.toString(),
                action,
                old.orderId(),
                old.customerId(),
                old.amount(),
                old.currency(),
                old.lines());
    }

    private static UUID commandId(UUID sagaId, String action) {
        return UUID.nameUUIDFromBytes((sagaId + ":" + action).getBytes(StandardCharsets.UTF_8));
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private <T> T decode(String value, Class<T> type) {
        try {
            return json.readValue(value, type);
        } catch (Exception failure) {
            throw new IllegalStateException("Invalid durable saga message", failure);
        }
    }

    public record Work(Command command, boolean exhausted) {}

    public record Status(
            UUID sagaId,
            long orderId,
            long customerId,
            String state,
            String failureCode,
            Instant updatedAt,
            List<String> history) {}
}
