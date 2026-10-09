package pl.sages.payment.infrastructure.grpc;

import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import pl.sages.payment.domain.payment.PaymentService;
import pl.sages.payment.domain.payment.PaymentStatus;

@ApplicationScoped
public class PaymentProcessing {
    private final PaymentService payments;

    @Inject
    public PaymentProcessing(PaymentService payments) {
        this.payments = payments;
    }

    public Multi<PaymentService.Progress> process(long orderId, long amount, String currency) {
        return Multi.createFrom()
                .items(PaymentStatus.WAITING, PaymentStatus.PROCESSING, PaymentStatus.SUCCESS)
                .onItem()
                .transformToUniAndConcatenate(
                        target ->
                                Uni.createFrom()
                                        .item(
                                                () ->
                                                        payments.simulate(
                                                                orderId, amount, currency, target))
                                        .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                                        .onItem()
                                        .delayIt()
                                        .by(Duration.ofMillis(100)))
                .skip()
                .repetitions();
    }
}
