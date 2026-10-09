package pl.sages.payment.infrastructure.grpc;

import io.grpc.Status;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import pl.sages.payment.domain.payment.PaymentService;

@ApplicationScoped
public class PaymentProcessing {
    private final PaymentService payments;

    @Inject
    public PaymentProcessing(PaymentService payments) {
        this.payments = payments;
    }

    public Multi<PaymentService.Progress> process(long orderId, long amount, String currency) {
        return Multi.createFrom()
                .deferred(
                        () -> {
                            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
                            return Uni.createFrom()
                                    .item(
                                            () -> {
                                                if (System.nanoTime() >= deadline) {
                                                    throw Status.DEADLINE_EXCEEDED
                                                            .withDescription(
                                                                    "Payment is still pending; read"
                                                                        + " its persisted status or"
                                                                        + " reconnect")
                                                            .asRuntimeException();
                                                }
                                                return payments.progress(orderId, amount, currency);
                                            })
                                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                                    .onItem()
                                    .delayIt()
                                    .by(Duration.ofMillis(100))
                                    .repeat()
                                    .whilst(progress -> !progress.terminal())
                                    .skip()
                                    .repetitions();
                        });
    }
}
