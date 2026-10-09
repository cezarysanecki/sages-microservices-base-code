package pl.sages.payment.infrastructure.saga;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.UUID;

@ApplicationScoped
public class ParticipantRows {
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void ensureCommand(UUID id, String fingerprint) {
        if (ProcessedSagaCommand.findById(id) == null) {
            var row = new ProcessedSagaCommand();
            row.commandId = id;
            row.payloadHash = fingerprint;
            row.resultJson = "{}";
            row.processedAt = Instant.now();
            row.persistAndFlush();
        }
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void ensureAccount(String id) {
        if (SagaPaymentAccount.findById(id) == null) {
            var account = new SagaPaymentAccount();
            account.accountId = id;
            account.balance = Long.MAX_VALUE;
            account.persistAndFlush();
        }
    }
}
