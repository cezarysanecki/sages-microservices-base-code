package pl.sages.payment.infrastructure.saga;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceException;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.ServiceUnavailableException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import pl.sages.payment.infrastructure.saga.SagaProtocol.Command;
import pl.sages.payment.infrastructure.saga.SagaProtocol.Reply;

@ApplicationScoped
public class SagaParticipant {
    private final ParticipantRows rows;
    private final ObjectMapper json;
    private final long rejectedCustomer;
    private final boolean refundUnavailable;

    public SagaParticipant(
            ParticipantRows rows,
            ObjectMapper json,
            @ConfigProperty(name = "training.saga.reject-customer", defaultValue = "-1")
                    long rejectedCustomer,
            @ConfigProperty(name = "training.saga.refund-unavailable", defaultValue = "false")
                    boolean refundUnavailable) {
        this.rows = rows;
        this.json = json;
        this.rejectedCustomer = rejectedCustomer;
        this.refundUnavailable = refundUnavailable;
    }

    @Transactional
    public void accept(Command command) {
        if (!List.of("charge", "refund").contains(command.action())) {
            throw new BadRequestException("Unknown participant action");
        }
        UUID expected =
                UUID.nameUUIDFromBytes(
                        (command.sagaId() + ":" + command.action())
                                .getBytes(StandardCharsets.UTF_8));
        if (!expected.equals(command.commandId())) {
            throw new BadRequestException("Command id does not match saga step");
        }
        String fingerprint = fingerprint(command);
        try {
            rows.ensureCommand(command.commandId(), fingerprint);
        } catch (PersistenceException concurrentInsert) {
            if (ProcessedSagaCommand.findById(command.commandId()) == null) {
                throw concurrentInsert;
            }
        }
        ProcessedSagaCommand processed =
                ProcessedSagaCommand.findById(command.commandId(), LockModeType.PESSIMISTIC_WRITE);
        if (!processed.payloadHash.equals(fingerprint)) {
            throw new BadRequestException("Command id reused with another payload");
        }
        if (!processed.resultJson.equals("{}")) {
            return;
        }
        Outcome outcome = effect(command);
        var reply =
                new Reply(
                        UUID.randomUUID(),
                        command.sagaId(),
                        command.commandId(),
                        command.action(),
                        outcome.accepted(),
                        outcome.code());
        String payload = encode(reply);
        processed.resultJson = payload;
        var outbox = new SagaReplyOutbox();
        outbox.messageId = reply.messageId();
        outbox.commandId = reply.commandId();
        outbox.payload = payload;
        outbox.persist();
    }

    @Transactional
    public Reply result(UUID commandId) {
        SagaReplyOutbox row = SagaReplyOutbox.find("commandId", commandId).firstResult();
        if (row == null) {
            throw new NotFoundException();
        }
        try {
            return json.readValue(row.payload, Reply.class);
        } catch (Exception malformed) {
            throw new IllegalStateException("Stored reply invalid", malformed);
        }
    }

    @Transactional
    public void acknowledge(UUID commandId) {
        SagaReplyOutbox row =
                SagaReplyOutbox.find("commandId", commandId)
                        .withLock(LockModeType.PESSIMISTIC_WRITE)
                        .firstResult();
        if (row == null) {
            throw new NotFoundException();
        }
        if (row.deliveredAt == null) {
            row.deliveredAt = Instant.now();
        }
    }

    private String fingerprint(Command command) {
        try {
            ObjectNode tree = json.valueToTree(command);
            tree.remove(List.of("messageId", "causationId"));
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(json.writeValueAsBytes(tree)));
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private record Outcome(boolean accepted, String code) {
        static Outcome ok() {
            return new Outcome(true, null);
        }

        static Outcome reject(String code) {
            return new Outcome(false, code);
        }
    }

    private Outcome effect(Command c) {
        long amount = Long.parseLong(c.amount());
        String accountId = c.customerId() + ":" + c.currency();
        if (c.action().equals("charge") && c.customerId() == rejectedCustomer) {
            return Outcome.reject("PAYMENT_DECLINED");
        }
        if (c.action().equals("refund") && refundUnavailable) {
            throw new ServiceUnavailableException("Controlled refund outage", 1L);
        }
        try {
            rows.ensureAccount(accountId);
        } catch (PersistenceException concurrentInsert) {
            if (SagaPaymentAccount.findById(accountId) == null) {
                throw concurrentInsert;
            }
        }
        SagaPaymentAccount account =
                SagaPaymentAccount.findById(accountId, LockModeType.PESSIMISTIC_WRITE);
        SagaPaymentLedger ledger =
                SagaPaymentLedger.findById(c.sagaId(), LockModeType.PESSIMISTIC_WRITE);
        if (ledger != null) {
            if (!accountId.equals(ledger.accountId) || amount != ledger.amount) {
                throw new BadRequestException("Payment payload differs");
            }
            if (c.action().equals("charge") || ledger.refundCount == 1) {
                return Outcome.ok();
            }
            account.balance = Math.addExact(account.balance, amount);
            ledger.refundCount = 1;
            return Outcome.ok();
        }
        if (c.action().equals("refund")) {
            return Outcome.reject("NO_CONFIRMED_CHARGE");
        }
        if (account.balance < amount) {
            return Outcome.reject("INSUFFICIENT_FUNDS");
        }
        account.balance = Math.subtractExact(account.balance, amount);
        ledger = new SagaPaymentLedger();
        ledger.sagaId = c.sagaId();
        ledger.accountId = accountId;
        ledger.amount = amount;
        ledger.chargeCount = 1;
        ledger.persist();
        return Outcome.ok();
    }
}
