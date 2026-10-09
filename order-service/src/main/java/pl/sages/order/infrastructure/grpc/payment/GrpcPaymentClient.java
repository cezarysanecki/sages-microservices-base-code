package pl.sages.order.infrastructure.grpc.payment;

import io.quarkus.grpc.GrpcClient;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import pl.sages.payment.infrastructure.model.PaymentRequest;
import pl.sages.payment.infrastructure.model.PaymentService;

@ApplicationScoped
public class GrpcPaymentClient {
    private final PaymentService service;
    private final Map<UUID, Progress> requests = new ConcurrentHashMap<>();

    @Inject
    public GrpcPaymentClient(@GrpcClient("PaymentService") PaymentService service) {
        this.service = service;
    }

    public synchronized UUID start(long orderId, long amount, String currency) {
        if (requests.size() >= 1000) {
            requests.entrySet().removeIf(entry -> entry.getValue().completed);
        }
        if (requests.size() >= 1000) {
            throw new IllegalStateException("Too many active payment streams");
        }
        UUID id = UUID.randomUUID();
        var progress = new Progress();
        requests.put(id, progress);
        var request =
                PaymentRequest.newBuilder()
                        .setOrderId(orderId)
                        .setAmount(amount)
                        .setCurrency(currency)
                        .build();
        service.processPayment(request)
                .ifNoItem()
                .after(Duration.ofSeconds(35))
                .fail()
                .subscribe()
                .with(
                        status -> progress.statuses.add(status.getCurrentStatus().name()),
                        failure -> {
                            progress.failure =
                                    io.grpc.Status.fromThrowable(failure).getCode().name();
                            progress.completed = true;
                        },
                        () -> progress.completed = true);
        return id;
    }

    public ProgressView progress(UUID id) {
        var progress = requests.get(id);
        if (progress == null) {
            return null;
        }
        boolean completed = progress.completed;
        return new ProgressView(List.copyOf(progress.statuses), completed, progress.failure);
    }

    private static class Progress {
        final List<String> statuses = new CopyOnWriteArrayList<>();
        volatile boolean completed;
        volatile String failure;
    }

    public record ProgressView(List<String> statuses, boolean completed, String failure) {}
}
