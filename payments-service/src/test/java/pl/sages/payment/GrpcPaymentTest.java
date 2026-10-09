package pl.sages.payment;

import static org.junit.jupiter.api.Assertions.*;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import pl.sages.payment.infrastructure.model.PaymentRequest;
import pl.sages.payment.infrastructure.model.PaymentServiceGrpc;
import pl.sages.payment.infrastructure.model.PaymentStatus;
import pl.sages.payment.infrastructure.model.Status;

@QuarkusTest
class GrpcPaymentTest {
    @TestHTTPResource URI base;
    @jakarta.inject.Inject pl.sages.payment.domain.payment.PaymentService payments;

    private ManagedChannel channel() {
        return ManagedChannelBuilder.forAddress(base.getHost(), base.getPort())
                .usePlaintext()
                .build();
    }

    @Test
    void streamHasThreeExplicitStatusesCompletesAndPreservesExactAmountAndCurrency()
            throws Exception {
        payments.register(UUID.randomUUID(), 12345, 9007199254740993L, "USD");
        var channel = channel();
        try {
            var stub =
                    PaymentServiceGrpc.newBlockingStub(channel)
                            .withDeadlineAfter(5, TimeUnit.SECONDS);
            var request =
                    PaymentRequest.newBuilder()
                            .setOrderId(12345)
                            .setAmount(9007199254740993L)
                            .setCurrency("USD")
                            .build();
            var iterator = stub.processPayment(request);
            var replies = new ArrayList<PaymentStatus>();
            iterator.forEachRemaining(replies::add);
            assertEquals(
                    List.of(Status.STATUS_WAITING, Status.STATUS_PROCESSING, Status.STATUS_SUCCESS),
                    replies.stream().map(PaymentStatus::getCurrentStatus).toList());
            assertEquals("SUCCESS", persistedStatus(12345));
            var repeated = new ArrayList<PaymentStatus>();
            stub.processPayment(request).forEachRemaining(repeated::add);
            assertEquals(
                    List.of(Status.STATUS_SUCCESS),
                    repeated.stream().map(PaymentStatus::getCurrentStatus).toList());
            assertEquals("SUCCESS", persistedStatus(12345));
            replies.forEach(
                    reply -> {
                        assertEquals(12345, reply.getOrderId());
                        assertEquals(9007199254740993L, reply.getAmount());
                        assertEquals("USD", reply.getCurrency());
                    });
        } finally {
            channel.shutdownNow();
            assertTrue(channel.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void oldRequestWithoutCurrencyKeepsPlnDefault() throws Exception {
        payments.register(UUID.randomUUID(), 123, 100, "PLN");
        var channel = channel();
        try {
            var stub =
                    PaymentServiceGrpc.newBlockingStub(channel)
                            .withDeadlineAfter(5, TimeUnit.SECONDS);
            var replies =
                    stub.processPayment(
                            PaymentRequest.newBuilder().setOrderId(123).setAmount(100).build());
            while (replies.hasNext()) {
                assertEquals("PLN", replies.next().getCurrency());
            }
        } finally {
            channel.shutdownNow();
            channel.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void invalidRequestReturnsGrpcInvalidArgument() throws Exception {
        var channel = channel();
        try {
            var stub =
                    PaymentServiceGrpc.newBlockingStub(channel)
                            .withDeadlineAfter(5, TimeUnit.SECONDS);
            var failure =
                    assertThrows(
                            StatusRuntimeException.class,
                            () ->
                                    stub.processPayment(
                                                    PaymentRequest.newBuilder()
                                                            .setOrderId(123)
                                                            .setAmount(-1)
                                                            .build())
                                            .hasNext());
            assertEquals(io.grpc.Status.Code.INVALID_ARGUMENT, failure.getStatus().getCode());
        } finally {
            channel.shutdownNow();
            channel.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private String persistedStatus(long order) {
        return io.restassured.RestAssured.get("/payments/order/" + order)
                .then()
                .statusCode(200)
                .extract()
                .path("status");
    }

    @Test
    void missingPaymentReturnsNotFound() throws Exception {
        var channel = channel();
        try {
            var failure =
                    assertThrows(
                            StatusRuntimeException.class,
                            () ->
                                    PaymentServiceGrpc.newBlockingStub(channel)
                                            .withDeadlineAfter(5, TimeUnit.SECONDS)
                                            .processPayment(
                                                    PaymentRequest.newBuilder()
                                                            .setOrderId(7654321)
                                                            .setAmount(100)
                                                            .build())
                                            .hasNext());
            assertEquals(io.grpc.Status.Code.NOT_FOUND, failure.getStatus().getCode());
            assertTrue(payments.find(7654321).isEmpty());
        } finally {
            channel.shutdownNow();
            channel.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void mismatchingAmountOrCurrencyCannotChangeRegisteredPayment() throws Exception {
        long order = 1234500;
        payments.register(UUID.randomUUID(), order, 100, "PLN");
        var channel = channel();
        try {
            var stub =
                    PaymentServiceGrpc.newBlockingStub(channel)
                            .withDeadlineAfter(5, TimeUnit.SECONDS);
            for (var request :
                    List.of(
                            PaymentRequest.newBuilder()
                                    .setOrderId(order)
                                    .setAmount(101)
                                    .setCurrency("PLN")
                                    .build(),
                            PaymentRequest.newBuilder()
                                    .setOrderId(order)
                                    .setAmount(100)
                                    .setCurrency("USD")
                                    .build())) {
                var failure =
                        assertThrows(
                                StatusRuntimeException.class,
                                () -> stub.processPayment(request).hasNext());
                assertEquals(
                        io.grpc.Status.Code.FAILED_PRECONDITION, failure.getStatus().getCode());
                assertEquals("WAITING", persistedStatus(order));
            }
        } finally {
            channel.shutdownNow();
            channel.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void resumesProcessingWithoutReplayingWaiting() throws Exception {
        long order = 1234560;
        payments.register(UUID.randomUUID(), order, 100, "PLN");
        payments.simulate(
                order, 100, "PLN", pl.sages.payment.domain.payment.PaymentStatus.PROCESSING);
        assertEquals("PROCESSING", persistedStatus(order));
        var channel = channel();
        try {
            var replies = new ArrayList<PaymentStatus>();
            PaymentServiceGrpc.newBlockingStub(channel)
                    .withDeadlineAfter(5, TimeUnit.SECONDS)
                    .processPayment(
                            PaymentRequest.newBuilder().setOrderId(order).setAmount(100).build())
                    .forEachRemaining(replies::add);
            assertEquals(
                    List.of(Status.STATUS_PROCESSING, Status.STATUS_SUCCESS),
                    replies.stream().map(PaymentStatus::getCurrentStatus).toList());
            assertEquals("SUCCESS", persistedStatus(order));
        } finally {
            channel.shutdownNow();
            channel.awaitTermination(5, TimeUnit.SECONDS);
        }
    }
}
