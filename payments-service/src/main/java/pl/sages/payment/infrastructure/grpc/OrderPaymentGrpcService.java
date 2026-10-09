package pl.sages.payment.infrastructure.grpc;

import io.quarkus.grpc.GrpcService;
import io.smallrye.mutiny.Multi;
import jakarta.inject.Inject;
import jakarta.persistence.NoResultException;
import pl.sages.payment.infrastructure.model.PaymentRequest;
import pl.sages.payment.infrastructure.model.PaymentService;
import pl.sages.payment.infrastructure.model.PaymentStatus;
import pl.sages.payment.infrastructure.model.Status;

@GrpcService
public class OrderPaymentGrpcService implements PaymentService {
    private final PaymentProcessing processing;

    @Inject
    public OrderPaymentGrpcService(PaymentProcessing processing) {
        this.processing = processing;
    }

    public Multi<PaymentStatus> processPayment(PaymentRequest request) {
        String currency = request.getCurrency().isBlank() ? "PLN" : request.getCurrency();
        if (request.getOrderId() <= 0
                || request.getAmount() < 0
                || !(currency.equals("PLN") || currency.equals("USD"))) {
            return Multi.createFrom()
                    .failure(
                            io.grpc.Status.INVALID_ARGUMENT
                                    .withDescription("Invalid payment request")
                                    .asRuntimeException());
        }
        return processing
                .process(request.getOrderId(), request.getAmount(), currency)
                .onItem()
                .transform(
                        progress ->
                                PaymentStatus.newBuilder()
                                        .setOrderId(progress.orderId())
                                        .setCurrentStatus(
                                                Status.valueOf(
                                                        "STATUS_" + progress.status().name()))
                                        .setLegacyStatus(progress.status().name())
                                        .setAmount(progress.amount())
                                        .setCurrency(progress.currency())
                                        .build())
                .onFailure(NoResultException.class)
                .transform(
                        failure ->
                                io.grpc.Status.NOT_FOUND
                                        .withDescription(
                                                "Register the payment by placing the order first")
                                        .asRuntimeException())
                .onFailure(IllegalArgumentException.class)
                .transform(
                        failure ->
                                io.grpc.Status.FAILED_PRECONDITION
                                        .withDescription(failure.getMessage())
                                        .asRuntimeException());
    }
}
