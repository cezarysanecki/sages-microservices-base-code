package pl.sages.order.infrastructure.saga;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import pl.sages.order.infrastructure.saga.SagaProtocol.Command;
import pl.sages.order.infrastructure.saga.SagaProtocol.Reply;

@ApplicationScoped
@Slf4j
public class SimpleSaga {
    private final SimpleSagaStore store;
    private final ProductSagaApi products;
    private final PaymentSagaApi payments;
    private final String authorization;

    public SimpleSaga(
            SimpleSagaStore store,
            @RestClient ProductSagaApi products,
            @RestClient PaymentSagaApi payments,
            @ConfigProperty(name = "training.saga.bearer") Optional<String> bearer) {
        this.store = store;
        this.products = products;
        this.payments = payments;
        this.authorization = bearer.map(value -> "Bearer " + value).orElse(null);
    }

    public SimpleSagaStore.Status start(long orderId) throws Exception {
        var start = store.begin(orderId);
        if (!start.created()) {
            return store.status(orderId);
        }
        var original = start.command();
        try {
            var reservation = execute(original);
            if (!reservation.accepted()) {
                store.move(original, "COMPENSATED", reservation.failureCode());
                return store.status(orderId);
            }
            store.move(original, "CHARGING", null);
            var payment = execute(step(original, "charge"));
            if (payment.accepted()) {
                store.move(original, "COMPLETED", null);
            } else {
                store.move(original, "RELEASING", payment.failureCode());
                var release = execute(step(original, "release"));
                store.move(
                        original,
                        release.accepted() ? "COMPENSATED" : "MANUAL_INTERVENTION",
                        release.accepted() ? payment.failureCode() : release.failureCode());
            }
        } catch (Exception failure) {
            // An unavailable response does not prove that the remote effect failed.
            store.move(original, "MANUAL_INTERVENTION", "UNCONFIRMED_STEP");
            log.warn("Simple saga needs verification sagaId={}", original.sagaId(), failure);
        }
        return store.status(orderId);
    }

    private Reply execute(Command command) {
        boolean product = command.action().equals("reserve") || command.action().equals("release");
        try (var accepted =
                product
                        ? products.command(authorization, command)
                        : payments.command(authorization, command)) {
            if (accepted.getStatus() != 202) {
                throw new IllegalStateException("Participant did not accept command");
            }
        }
        try (var result =
                product
                        ? products.result(authorization, command.commandId())
                        : payments.result(authorization, command.commandId())) {
            if (result.getStatus() != 200) {
                throw new IllegalStateException("Participant result unavailable");
            }
            var reply = result.readEntity(Reply.class);
            if (!command.commandId().equals(reply.commandId())
                    || !command.sagaId().equals(reply.sagaId())
                    || !command.action().equals(reply.action())) {
                throw new IllegalStateException("Reply does not match command");
            }
            return reply;
        }
    }

    private static Command step(Command original, String action) {
        return new Command(
                UUID.randomUUID(),
                original.sagaId(),
                SimpleSagaStore.commandId(original.sagaId(), action),
                original.messageId().toString(),
                action,
                original.orderId(),
                original.customerId(),
                original.amount(),
                original.currency(),
                original.lines());
    }
}
