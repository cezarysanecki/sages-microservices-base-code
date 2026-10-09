package pl.sages.product.infrastructure.saga;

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
}
