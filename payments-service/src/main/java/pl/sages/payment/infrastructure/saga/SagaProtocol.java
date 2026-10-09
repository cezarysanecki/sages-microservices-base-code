package pl.sages.payment.infrastructure.saga;

import java.util.List;
import java.util.UUID;

public final class SagaProtocol {
    private SagaProtocol() {}

    public record Line(long productId, int quantity) {}

    public record Command(
            UUID messageId,
            UUID sagaId,
            UUID commandId,
            String causationId,
            String action,
            long orderId,
            long customerId,
            String amount,
            String currency,
            List<Line> lines) {
        public Command {
            if (messageId == null
                    || sagaId == null
                    || commandId == null
                    || orderId < 1
                    || customerId < 1
                    || action == null
                    || amount == null
                    || currency == null
                    || lines == null) {
                throw new IllegalArgumentException("Incomplete saga command");
            }
            if (!amount.matches("0|[1-9][0-9]*")
                    || Long.parseLong(amount) < 0
                    || !List.of("PLN", "USD").contains(currency)) {
                throw new IllegalArgumentException("Invalid money");
            }
            lines = List.copyOf(lines);
            if (lines.isEmpty()
                    || lines.stream().anyMatch(l -> l.productId() < 1 || l.quantity() < 1)
                    || lines.stream().map(Line::productId).distinct().count() != lines.size()) {
                throw new IllegalArgumentException("Invalid inventory lines");
            }
        }
    }

    public record Reply(
            UUID messageId,
            UUID sagaId,
            UUID commandId,
            String action,
            boolean accepted,
            String failureCode) {}
}
