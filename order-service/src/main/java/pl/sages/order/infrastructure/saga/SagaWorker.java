package pl.sages.order.infrastructure.saga;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import pl.sages.order.infrastructure.saga.SagaProtocol.Command;
import pl.sages.order.infrastructure.saga.SagaProtocol.Reply;

@ApplicationScoped
@Slf4j
public class SagaWorker {
    private final SagaStore store;
    private final ObjectMapper json;
    private final boolean enabled;
    private final boolean labFailpoints;
    private final ProductSagaApi products;
    private final PaymentSagaApi payments;
    private final String bearer;
    private final String failpoint;
    private final String failpointFile;

    public SagaWorker(
            SagaStore store,
            ObjectMapper json,
            @ConfigProperty(name = "training.saga.enabled", defaultValue = "false") boolean enabled,
            @RestClient ProductSagaApi products,
            @RestClient PaymentSagaApi payments,
            @ConfigProperty(name = "training.saga.bearer") Optional<String> bearer,
            @ConfigProperty(name = "training.saga.lab-failpoints", defaultValue = "false")
                    boolean labFailpoints,
            @ConfigProperty(name = "training.saga.failpoint") Optional<String> failpoint,
            @ConfigProperty(name = "training.saga.failpoint-file") Optional<String> failpointFile) {
        this.store = store;
        this.json = json;
        this.enabled = enabled;
        this.products = products;
        this.payments = payments;
        this.bearer = bearer.orElse("");
        this.labFailpoints = labFailpoints;
        this.failpoint = failpoint.orElse("");
        this.failpointFile = failpointFile.orElse("");
        if (labFailpoints && this.failpointFile.isBlank()) {
            throw new IllegalArgumentException("Failpoints require an explicit marker file");
        }
    }

    // Claims/results use their own transactions; HTTP is outside every database transaction.
    @Scheduled(every = "1s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        if (!enabled) {
            return;
        }
        var work = store.claim();
        if (work == null) {
            return;
        }
        var command = work.command();
        if (work.exhausted()) {
            store.retry(command, "RETRY_EXHAUSTED");
            return;
        }
        boolean product = command.action().equals("reserve") || command.action().equals("release");
        String authorization = bearer.isBlank() ? null : "Bearer " + bearer;
        try {
            if (command.action().equals("reserve")) {
                crash("after-start", command);
            }
            if (command.action().equals("release")) {
                crash("before-release", command);
            }
            try (var accepted =
                    product
                            ? products.command(authorization, command)
                            : payments.command(authorization, command)) {
                requireStatus(accepted.getStatus(), 202);
            }
            crash("after-" + command.action(), command);
            try (var response =
                    product
                            ? products.result(authorization, command.commandId())
                            : payments.result(authorization, command.commandId())) {
                requireStatus(response.getStatus(), 200);
                store.apply(response.readEntity(Reply.class));
            }
            // Loss of this ACK does not undo the confirmed local result. Replies remain durable.
            try {
                try (var ack =
                        product
                                ? products.acknowledge(authorization, command.commandId())
                                : payments.acknowledge(authorization, command.commandId())) {
                    requireStatus(ack.getStatus(), 204);
                }
            } catch (Exception ignored) {
                log.warn("Saga reply ACK unavailable; durable reply retained");
            }
        } catch (PermanentParticipantRejection rejected) {
            store.stopForManual(command, "HTTP_" + rejected.status);
        } catch (ParticipantUnavailable unavailable) {
            store.retry(command, "PARTICIPANT_UNAVAILABLE");
        } catch (Exception failure) {
            log.warn("Saga step retry: {}", failure.getClass().getSimpleName());
            store.retry(command, "DELIVERY_OR_PROCESSING_FAILED");
        }
    }

    private static void requireStatus(int actual, int expected) {
        if (actual == expected) {
            return;
        }
        if (actual == 408 || actual == 429 || actual >= 500) {
            throw new ParticipantUnavailable();
        }
        throw new PermanentParticipantRejection(actual);
    }

    private void crash(String point, Command command) throws Exception {
        if (labFailpoints && failpoint.equals(point)) {
            Files.writeString(Path.of(failpointFile), json.writeValueAsString(command));
            Runtime.getRuntime().halt(86);
        }
    }

    private static class PermanentParticipantRejection extends RuntimeException {
        private final int status;

        PermanentParticipantRejection(int status) {
            this.status = status;
        }
    }

    private static class ParticipantUnavailable extends RuntimeException {}
}
