package pl.sages.payment.infrastructure.bank;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;

@ApplicationScoped
@Slf4j
public class BankWorker {
    private final BankCommandStore store;
    private final BankApi operator;
    private final boolean enabled;
    private volatile boolean stopping;

    @Inject
    public BankWorker(
            BankCommandStore store,
            @RestClient BankApi operator,
            @ConfigProperty(name = "bank.enabled") boolean enabled) {
        this.store = store;
        this.operator = operator;
        this.enabled = enabled;
    }

    void shutdown(@Observes ShutdownEvent ignored) {
        stopping = true;
    }

    @Scheduled(every = "1s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void scheduled() {
        if (!enabled || stopping) {
            return;
        }
        for (UUID id : store.pending()) {
            if (stopping) {
                return;
            }
            try {
                dispatch(id, false);
            } catch (RuntimeException failure) {
                store.failed(id);
                log.warn("Bank command retry commandId={}", id);
            }
        }
    }

    public void dispatch(UUID commandId, boolean interruptAfterResponse) {
        var command = store.load(commandId);
        if (command == null) {
            return;
        }
        try {
            var authorization =
                    operator.authorize(
                            command.commandId().toString(),
                            new BankAuthorizationRequest(
                                    command.orderId(),
                                    Long.toString(command.amount()),
                                    command.currency()));
            UUID authorizationId = authorization.authorizationId();
            if (authorizationId == null) {
                throw new IllegalStateException("Operator returned no authorization identifier");
            }
            if (interruptAfterResponse) {
                throw new ControlledInterruption();
            }
            store.sent(command.commandId(), authorizationId);
        } catch (RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    public static class ControlledInterruption extends RuntimeException {
        public ControlledInterruption() {
            super("Simulated worker termination after operator response");
        }
    }
}
